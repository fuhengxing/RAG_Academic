package com.ai.ragadb.rag.service.impl;

import com.ai.ragadb.rag.RagRetrievalParams;
import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.model.Bm25DocChunk;
import com.ai.ragadb.rag.service.Bm25SearchService;
import com.ai.ragadb.rag.service.QueryRewriteService;
import com.ai.ragadb.rag.service.RagRetrievalService;
import com.ai.ragadb.rag.service.RerankService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 检索编排：双语改写（中文/英文查询）→ BM25 top15 + 向量 top15（每条查询各跑一路）→
 * RRF(k=60) 按 chunkId 去重取 top10 → 重排取 topN。
 * 每路独立降级：BM25 失败走纯向量、向量失败走纯 BM25、重排失败按融合分数序取 topN、
 * 双路皆败抛出异常由调用方给出检索不可用提示。
 */
@Slf4j
@Service
public class RagRetrievalServiceImpl implements RagRetrievalService {

    private final RagProperties properties;
    private final QueryRewriteService queryRewriteService;
    private final Bm25SearchService bm25SearchService;
    private final RerankService rerankService;
    private final VectorStore vectorStore;
    private final MeterRegistry meterRegistry;

    private final Timer rewriteTimer;
    private final Timer bm25Timer;
    private final Timer vectorTimer;
    private final Timer rerankTimer;
    private final Timer totalTimer;
    private final Counter bm25Degradation;
    private final Counter vectorDegradation;
    private final Counter rerankDegradation;
    private final DistributionSummary bm25Hits;
    private final DistributionSummary vectorHits;
    private final DistributionSummary rrfHits;
    private final DistributionSummary finalHits;
    private final DistributionSummary rerankScore;
    private final Counter cascadeSkip;
    private final Map<String, Counter> modeCounters = new ConcurrentHashMap<>();

    public RagRetrievalServiceImpl(RagProperties properties,
                                   QueryRewriteService queryRewriteService,
                                   Bm25SearchService bm25SearchService,
                                   RerankService rerankService,
                                   VectorStore vectorStore,
                                   MeterRegistry meterRegistry) {
        this.properties = properties;
        this.queryRewriteService = queryRewriteService;
        this.bm25SearchService = bm25SearchService;
        this.rerankService = rerankService;
        this.vectorStore = vectorStore;
        this.meterRegistry = meterRegistry;

        this.rewriteTimer = meterRegistry.timer("rag_retrieval_latency_seconds", "phase", "rewrite");
        this.bm25Timer = meterRegistry.timer("rag_retrieval_latency_seconds", "phase", "bm25");
        this.vectorTimer = meterRegistry.timer("rag_retrieval_latency_seconds", "phase", "vector");
        this.rerankTimer = meterRegistry.timer("rag_retrieval_latency_seconds", "phase", "rerank");
        this.totalTimer = meterRegistry.timer("rag_retrieval_latency_seconds", "phase", "total");
        this.bm25Degradation = meterRegistry.counter("rag_retrieval_degradation_total", "phase", "bm25");
        this.vectorDegradation = meterRegistry.counter("rag_retrieval_degradation_total", "phase", "vector");
        this.rerankDegradation = meterRegistry.counter("rag_retrieval_degradation_total", "phase", "rerank");
        this.bm25Hits = meterRegistry.summary("rag_retrieval_hits", "stage", "bm25");
        this.vectorHits = meterRegistry.summary("rag_retrieval_hits", "stage", "vector");
        this.rrfHits = meterRegistry.summary("rag_retrieval_hits", "stage", "rrf");
        this.finalHits = meterRegistry.summary("rag_retrieval_hits", "stage", "final");
        this.rerankScore = meterRegistry.summary("rag_rerank_score");
        this.cascadeSkip = meterRegistry.counter("rag_retrieval_cascade_skip_total");
    }

    @Override
    public RagRetrievalResult retrieve(Long userId, Long conversationId, RagScope scope,
                                       String question, List<Message> history) {
        return retrieve(userId, conversationId, scope, question, history, null);
    }

    @Override
    public RagRetrievalResult retrieve(Long userId, Long conversationId, RagScope scope,
                                       String question, List<Message> history, RagRetrievalParams override) {
        RagRetrievalParams params = override == null ? RagRetrievalParams.from(properties) : override;
        long started = System.nanoTime();

        boolean cjk = containsCjk(question);
        long tRewrite = System.nanoTime();
        QueryRewriteService.RewriteResult rewriteResult = queryRewriteService.rewrite(userId, conversationId, question, history);
        rewriteTimer.record(System.nanoTime() - tRewrite, TimeUnit.NANOSECONDS);
        String primary = rewriteResult.primary(cjk);
        String secondary = params.dualLanguage() ? rewriteResult.secondary(cjk) : null;
        boolean dual = secondary != null && !secondary.isBlank() && !secondary.equals(primary);
        boolean rewritten = !primary.equals(question);

        StringBuilder mode = new StringBuilder(rewritten ? (dual ? "rewrite-bi+" : "rewrite+") : "");
        List<String> queries = dual ? List.of(primary, secondary) : List.of(primary);
        SearchOutcome bm25Outcome = searchBm25(scope, params, queries, mode);
        SearchOutcome vectorOutcome = searchVector(scope, params, queries, mode);

        if (bm25Outcome.merged().isEmpty() && vectorOutcome.merged().isEmpty()) {
            throw new RuntimeException("双路检索均不可用");
        }

        List<List<ScoredChunk>> candidateLists = new ArrayList<>();
        candidateLists.addAll(bm25Outcome.perQuery());
        candidateLists.addAll(vectorOutcome.perQuery());
        // 前段是 BM25 各查询结果、后段是向量各查询结果（跨路条件判定依赖该顺序）
        FusionResult fusionResult = fuse(candidateLists, bm25Outcome.perQuery().size(), params);
        List<ScoredChunk> merged = fusionResult.chunks();
        mode.append("+rrf");

        // 双路各自 top1 的去重键（强共识级联判定用；某路为空则置 null）
        String bm25TopKey = bm25Outcome.merged().isEmpty() ? null : keyOf(bm25Outcome.merged().get(0));
        String vectorTopKey = vectorOutcome.merged().isEmpty() ? null : keyOf(vectorOutcome.merged().get(0));
        RerankOutcome rerankOutcome = rerank(scope, params, primary, merged, fusionResult,
                bm25TopKey, vectorTopKey, mode);

        RetrievalDiagnostics diagnostics = new RetrievalDiagnostics(
                rewritten,
                bm25Outcome.merged().stream().map(ScoredChunk::chunkId).toList(),
                vectorOutcome.merged().stream().map(ScoredChunk::chunkId).toList(),
                merged.stream().map(ScoredChunk::chunkId).toList(),
                rerankOutcome.scores(),
                bm25Outcome.ms(),
                vectorOutcome.ms(),
                rerankOutcome.rerankMs(),
                (System.nanoTime() - started) / 1_000_000,
                fusionResult.top1Score(),
                rerankOutcome.cascadeSkipped());

        String searchQuery = dual ? primary + " || " + secondary : primary;
        log.info("RAG 检索完成 convId={} mode={} bm25={} vector={} final={} query={}",
                conversationId, mode, bm25Outcome.merged().size(), vectorOutcome.merged().size(),
                rerankOutcome.chunks().size(), searchQuery);

        long totalMs = (System.nanoTime() - started) / 1_000_000;
        totalTimer.record(totalMs, TimeUnit.MILLISECONDS);
        bm25Timer.record(bm25Outcome.ms(), TimeUnit.MILLISECONDS);
        vectorTimer.record(vectorOutcome.ms(), TimeUnit.MILLISECONDS);
        rerankTimer.record(rerankOutcome.rerankMs(), TimeUnit.MILLISECONDS);
        bm25Hits.record(bm25Outcome.merged().size());
        vectorHits.record(vectorOutcome.merged().size());
        rrfHits.record(merged.size());
        finalHits.record(rerankOutcome.chunks().size());
        for (RetrievalDiagnostics.RerankScore s : rerankOutcome.scores()) {
            rerankScore.record(s.score());
        }
        modeCounters.computeIfAbsent(mode.toString(),
                        m -> Counter.builder("rag_retrieval_mode_total").tag("mode", m).register(meterRegistry))
                .increment();

        return new RagRetrievalResult(rerankOutcome.chunks(), searchQuery, mode.toString(), diagnostics);
    }

    /** BM25 检索：对每条查询各跑一次，跨查询结果按 chunkId 去重合并 */
    private SearchOutcome searchBm25(RagScope scope, RagRetrievalParams params, List<String> queries,
                                     StringBuilder mode) {
        long t0 = System.nanoTime();
        if (!params.bm25Enabled() || scope.knowledgeBaseId() == null) {
            return new SearchOutcome(List.of(), List.of(), 0);
        }
        try {
            Long docId = scope.singleDocument() ? scope.documentId() : null;
            List<List<ScoredChunk>> perQuery = new ArrayList<>(queries.size());
            List<ScoredChunk> merged = new ArrayList<>();
            for (String q : queries) {
                List<Bm25SearchService.Bm25Hit> hits = bm25SearchService.search(
                        scope.knowledgeBaseId(), docId, q, params.bm25TopK());
                List<ScoredChunk> chunks = hits.stream().map(h -> fromBm25(h.chunk())).toList();
                perQuery.add(chunks);
                mergeInto(merged, chunks);
            }
            mode.append("bm25+");
            return new SearchOutcome(perQuery, merged, (System.nanoTime() - t0) / 1_000_000);
        } catch (Exception e) {
            log.warn("BM25 检索失败，降级为纯向量 err={}", e.getMessage());
            bm25Degradation.increment();
            return new SearchOutcome(List.of(), List.of(), (System.nanoTime() - t0) / 1_000_000);
        }
    }

    /** 向量检索：对每条查询各 embedding+检索一次，跨查询结果按 chunkId 去重合并 */
    private SearchOutcome searchVector(RagScope scope, RagRetrievalParams params, List<String> queries,
                                       StringBuilder mode) {
        long t0 = System.nanoTime();
        try {
            List<List<ScoredChunk>> perQuery = new ArrayList<>(queries.size());
            List<ScoredChunk> merged = new ArrayList<>();
            for (String q : queries) {
                List<Document> hits = vectorStore.similaritySearch(SearchRequest.builder()
                        .query(q)
                        .topK(params.vectorTopK())
                        .similarityThreshold(params.vectorThreshold())
                        .filterExpression(scope.filterExpression())
                        .build());
                List<ScoredChunk> chunks = hits.stream().map(h -> fromVector(h)).toList();
                perQuery.add(chunks);
                mergeInto(merged, chunks);
            }
            mode.append("vector+");
            return new SearchOutcome(perQuery, merged, (System.nanoTime() - t0) / 1_000_000);
        } catch (Exception e) {
            log.warn("向量检索失败，降级为纯 BM25 err={}", e.getMessage());
            vectorDegradation.increment();
            return new SearchOutcome(List.of(), List.of(), (System.nanoTime() - t0) / 1_000_000);
        }
    }

    /**
     * RRF 融合多路候选（各路的排名在融合中保持独立），按 chunkId 去重取 fusionTopK。
     * 同时记录 top1 的分数与来源路掩码（级联短路判定用）。
     *
     * @param bm25ListCount candidateLists 前段中属于 BM25 路的列表数
     */
    private FusionResult fuse(List<List<ScoredChunk>> candidateLists, int bm25ListCount,
                              RagRetrievalParams params) {
        int k = params.fusionK();
        Map<String, FusionEntry> merged = new LinkedHashMap<>();
        for (int listIdx = 0; listIdx < candidateLists.size(); listIdx++) {
            int sourceMask = listIdx < bm25ListCount ? SOURCE_BM25 : SOURCE_VECTOR;
            List<ScoredChunk> list = candidateLists.get(listIdx);
            for (int i = 0; i < list.size(); i++) {
                ScoredChunk c = list.get(i);
                merged.merge(keyOf(c), new FusionEntry(c, 1.0 / (k + i + 1), sourceMask),
                        (a, b) -> new FusionEntry(a.chunk, a.score + b.score, a.sourceMask | b.sourceMask));
            }
        }
        List<FusionEntry> sorted = new ArrayList<>(merged.values());
        sorted.sort(Comparator.comparingDouble(FusionEntry::score).reversed());
        int limit = Math.min(sorted.size(), params.fusionTopK());
        List<ScoredChunk> result = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            result.add(sorted.get(i).chunk);
        }
        FusionEntry top = sorted.isEmpty() ? null : sorted.get(0);
        return new FusionResult(result, top == null ? null : top.score, top == null ? null : keyOf(top.chunk), top == null ? 0 : top.sourceMask);
    }

    private RerankOutcome rerank(RagScope scope, RagRetrievalParams params, String searchQuery,
                                 List<ScoredChunk> merged, FusionResult fusion,
                                 String bm25TopKey, String vectorTopKey, StringBuilder mode) {
        long t0 = System.nanoTime();
        int topN = params.rerankTopN();
        if (!params.rerankEnabled() || merged.isEmpty()) {
            mode.append("-rrf-order");
            return new RerankOutcome(takeTop(merged, topN), List.of(), 0, false);
        }
        // 级联短路：仅当 RRF top1 同时是 BM25 路与向量路的各自 top1（双路强共识）且分数达标时跳过重排。
        // 仅要求"双路都命中"会显著损失精度（评测：Recall -19%、MRR -48%），故必须双路 top1 一致。
        if (params.cascadeEnabled()
                && fusion.top1Key() != null
                && fusion.top1Score() != null
                && fusion.top1Score() >= params.cascadeRrfThreshold()
                && fusion.top1Key().equals(bm25TopKey)
                && fusion.top1Key().equals(vectorTopKey)) {
            mode.append("-cascade-skip");
            cascadeSkip.increment();
            return new RerankOutcome(takeTop(merged, topN), List.of(), 0, true);
        }
        List<String> docs = merged.stream().map(ScoredChunk::content).toList();
        List<RerankService.Scored> scored = rerankService.rerank(searchQuery, docs, topN);
        long rerankMs = (System.nanoTime() - t0) / 1_000_000;
        if (scored.isEmpty()) {
            mode.append("-rrf-order");
            rerankDegradation.increment();
            return new RerankOutcome(takeTop(merged, topN), List.of(), rerankMs, false);
        }
        mode.append("-rerank");
        List<ScoredChunk> result = new ArrayList<>(scored.size());
        List<RetrievalDiagnostics.RerankScore> scores = new ArrayList<>(scored.size());
        for (RerankService.Scored s : scored) {
            ScoredChunk chunk = merged.get(s.index());
            result.add(chunk);
            scores.add(new RetrievalDiagnostics.RerankScore(chunk.chunkId(), s.score()));
        }
        return new RerankOutcome(result, scores, rerankMs, false);
    }

    private static List<ScoredChunk> takeTop(List<ScoredChunk> list, int n) {
        return list.size() <= n ? list : list.subList(0, n);
    }

    private static void mergeInto(List<ScoredChunk> target, List<ScoredChunk> source) {
        Set<String> keys = new HashSet<>();
        for (ScoredChunk c : target) {
            keys.add(keyOf(c));
        }
        for (ScoredChunk c : source) {
            if (keys.add(keyOf(c))) {
                target.add(c);
            }
        }
    }

    private static ScoredChunk fromBm25(Bm25DocChunk chunk) {
        return new ScoredChunk(chunk.getChunkId(), chunk.getPdfId(), chunk.getDocumentName(),
                chunk.getPageNumber(), chunk.getSectionPath(), chunk.getContent());
    }

    private static ScoredChunk fromVector(Document hit) {
        Map<String, Object> md = hit.getMetadata();
        Long chunkId = parseChunkId(md.get("chunk_id"));
        Integer page = md.get("page_number") instanceof Number n ? n.intValue() : null;
        String sectionPath = String.valueOf(md.getOrDefault("section_path", ""));
        if ("null".equals(sectionPath)) {
            sectionPath = "";
        }
        return new ScoredChunk(chunkId,
                String.valueOf(md.getOrDefault("document_id", "")),
                String.valueOf(md.getOrDefault("document_name", "")),
                page, sectionPath, hit.getText());
    }

    /** Chroma 返回的 chunk_id 可能是 Number 也可能是 "910" / "910.0" 形式的字符串 */
    private static Long parseChunkId(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.endsWith(".0") ? s.substring(0, s.length() - 2) : s);
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    /** 去重键：优先 chunkId，缺失时退化为 pdfId+内容哈希 */
    private static String keyOf(ScoredChunk c) {
        if (c.chunkId() != null) {
            return "c:" + c.chunkId();
        }
        return "h:" + c.pdfId() + ":" + Integer.toHexString(c.content().hashCode());
    }

    private static boolean containsCjk(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.UnicodeScript.of(text.charAt(i)) == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    private record FusionEntry(ScoredChunk chunk, double score, int sourceMask) {
    }

    private record FusionResult(List<ScoredChunk> chunks, Double top1Score, String top1Key, int top1SourceMask) {
    }

    private record SearchOutcome(List<List<ScoredChunk>> perQuery, List<ScoredChunk> merged, long ms) {
    }

    private record RerankOutcome(List<ScoredChunk> chunks, List<RetrievalDiagnostics.RerankScore> scores,
                                 long rerankMs, boolean cascadeSkipped) {
    }

    /** 候选来源路位标记：BM25 与向量双路 */
    private static final int SOURCE_BM25 = 1;
    private static final int SOURCE_VECTOR = 2;
}
