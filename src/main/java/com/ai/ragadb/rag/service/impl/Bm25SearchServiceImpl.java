package com.ai.ragadb.rag.service.impl;

import com.ai.ragadb.mapper.DocumentChunkMapper;
import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.model.Bm25DocChunk;
import com.ai.ragadb.rag.service.Bm25SearchService;
import com.huaban.analysis.jieba.JiebaSegmenter;
import com.huaban.analysis.jieba.SegToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存 BM25 实现：语料为 document_chunk 表 enabled=1 且文献 READY 的切块，
 * 按 kbId 懒加载构建索引；索引带 TTL 兜底（写路径 evict 之外的自愈），
 * 数据量小（单文献数十块），重建开销毫秒级。
 */
@Slf4j
@Service
public class Bm25SearchServiceImpl implements Bm25SearchService {

    private static final Set<String> STOP_WORDS = Set.of(
            "一个", "一种", "可以", "进行", "通过", "以及", "对于", "关于", "其中", "之间",
            "并且", "或者", "如果", "因为", "所以", "但是", "然后", "这样", "那样", "什么",
            "怎么", "如何", "这个", "那个", "本文", "我们", "他们", "这些", "那些", "已经",
            "需要", "相关", "主要", "基于", "采用", "提出",
            // 英文常见停用词（双语检索后英文查询会参与 BM25，滤除低信息量词项）
            "the", "a", "an", "and", "or", "of", "to", "in", "on", "at", "for", "with",
            "from", "by", "is", "are", "was", "were", "be", "been", "being", "this",
            "that", "these", "those", "it", "its", "their", "they", "we", "you", "he",
            "she", "which", "who", "whom", "what", "where", "when", "how", "why",
            "as", "but", "not", "no", "than", "then", "them", "his", "her", "our",
            "your", "have", "has", "had", "do", "does", "did", "will", "would", "can",
            "could", "may", "might", "shall", "should", "about", "into", "over", "under",
            "between", "during", "after", "before", "such", "more", "most", "also",
            "use", "using", "used", "based");

    private final DocumentChunkMapper documentChunkMapper;
    private final RagProperties properties;
    private final JiebaSegmenter segmenter = new JiebaSegmenter();

    /** 分词结果缓存（按原文），避免重复分词 */
    private final Map<String, List<String>> tokenCache = new ConcurrentHashMap<>();

    private final Map<Long, IndexEntry> indexCache = new ConcurrentHashMap<>();
    private final Map<Long, Object> buildLocks = new ConcurrentHashMap<>();

    public Bm25SearchServiceImpl(DocumentChunkMapper documentChunkMapper, RagProperties properties) {
        this.documentChunkMapper = documentChunkMapper;
        this.properties = properties;
    }

    @Override
    public List<Bm25Hit> search(Long kbId, Long docId, String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        Bm25Index index = getIndex(kbId);
        if (index == null) {
            return List.of();
        }
        List<String> terms = tokenize(query);
        if (terms.isEmpty()) {
            return List.of();
        }

        double[] idf = new double[terms.size()];
        for (int i = 0; i < terms.size(); i++) {
            int df = index.df().getOrDefault(terms.get(i), 0);
            idf[i] = Math.log(1 + (index.n() - df + 0.5) / (df + 0.5));
        }

        List<Bm25Hit> hits = new ArrayList<>();
        for (Map.Entry<Long, Map<String, Integer>> e : index.tf().entrySet()) {
            Long chunkId = e.getKey();
            Bm25DocChunk chunk = index.meta().get(chunkId);
            if (docId != null && !chunk.getDocumentId().equals(docId)) {
                continue;
            }
            double score = score(index, chunkId, e.getValue(), terms, idf);
            if (score > 0) {
                hits.add(new Bm25Hit(chunk, score));
            }
        }
        hits.sort(Comparator.comparingDouble(Bm25Hit::score).reversed());
        return hits.size() <= topK ? hits : hits.subList(0, topK);
    }

    @Override
    public void evict(Long kbId) {
        indexCache.remove(kbId);
    }

    private double score(Bm25Index index, Long chunkId, Map<String, Integer> tf, List<String> terms, double[] idf) {
        double k1 = properties.getBm25().getK1();
        double b = properties.getBm25().getB();
        int dl = index.docLen().getOrDefault(chunkId, 0);
        if (dl == 0) {
            return 0;
        }
        double bm25 = 0;
        for (int i = 0; i < terms.size(); i++) {
            int f = tf.getOrDefault(terms.get(i), 0);
            if (f == 0) {
                continue;
            }
            double tfNorm = f * (k1 + 1) / (f + k1 * (1 - b + b * dl / index.avgDocLen()));
            bm25 += idf[i] * tfNorm;
        }
        return bm25;
    }

    private Bm25Index getIndex(Long kbId) {
        IndexEntry entry = indexCache.get(kbId);
        long now = System.currentTimeMillis();
        if (entry != null && now - entry.buildTime() < properties.getBm25().getIndexTtl().toMillis()) {
            return entry.index();
        }
        Object lock = buildLocks.computeIfAbsent(kbId, k -> new Object());
        synchronized (lock) {
            entry = indexCache.get(kbId);
            if (entry != null && now - entry.buildTime() < properties.getBm25().getIndexTtl().toMillis()) {
                return entry.index();
            }
            Bm25Index index = buildIndex(kbId);
            indexCache.put(kbId, new IndexEntry(index, now));
            return index;
        }
    }

    private Bm25Index buildIndex(Long kbId) {
        List<Bm25DocChunk> chunks = documentChunkMapper.selectEnabledByKnowledgeBaseId(kbId);
        Map<Long, Map<String, Integer>> tf = new HashMap<>();
        Map<Long, Integer> docLen = new HashMap<>();
        Map<Long, Bm25DocChunk> meta = new HashMap<>();
        Map<String, Integer> df = new HashMap<>();
        int totalLen = 0;

        for (Bm25DocChunk chunk : chunks) {
            Map<String, Integer> termFreq = new HashMap<>();
            for (String term : tokenize(chunk.getContent())) {
                termFreq.merge(term, 1, Integer::sum);
            }
            int len = termFreq.values().stream().mapToInt(Integer::intValue).sum();
            tf.put(chunk.getChunkId(), termFreq);
            docLen.put(chunk.getChunkId(), len);
            meta.put(chunk.getChunkId(), chunk);
            totalLen += len;
            for (String term : termFreq.keySet()) {
                df.merge(term, 1, Integer::sum);
            }
        }

        double avgDocLen = chunks.isEmpty() ? 0 : (double) totalLen / chunks.size();
        log.info("BM25 索引构建完成 kbId={} chunks={} avgDocLen={}", kbId, chunks.size(), avgDocLen);
        return new Bm25Index(tf, docLen, meta, df, chunks.size(), avgDocLen);
    }

    private List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return tokenCache.computeIfAbsent(text, this::doTokenize);
    }

    private List<String> doTokenize(String text) {
        List<String> result = new ArrayList<>();
        List<SegToken> tokens = segmenter.process(text.toLowerCase(Locale.ROOT), JiebaSegmenter.SegMode.SEARCH);
        Set<String> seen = new HashSet<>();
        for (SegToken token : tokens) {
            String t = token.word.trim();
            if (t.length() < 2 || STOP_WORDS.contains(t) || !seen.add(t)) {
                continue;
            }
            result.add(t);
        }
        return result;
    }

    private record IndexEntry(Bm25Index index, long buildTime) {
    }

    private record Bm25Index(Map<Long, Map<String, Integer>> tf,
                             Map<Long, Integer> docLen,
                             Map<Long, Bm25DocChunk> meta,
                             Map<String, Integer> df,
                             int n,
                             double avgDocLen) {
    }
}
