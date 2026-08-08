package com.ai.ragadb.rag.service.impl;

import com.ai.ragadb.constants.RedisKeyConstants;
import com.ai.ragadb.domain.vo.CitationVO;
import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.service.RagCacheService;
import com.ai.ragadb.rag.service.RagRetrievalService.RagScope;
import com.ai.ragadb.utils.RedisLockUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

/**
 * 双级语义缓存实现：
 * Level 1 exact——Redis md5 精确 key，O(1) 命中，零 embedding 调用；
 * Level 2 semantic——ragadb_qa_cache 集合存问题向量（metadata 含 redis_key），相似度达阈值后从 Redis 取答案。
 * 失效：文献重解析/删除时按 scope filterExpression 删向量，阻断新命中；Redis 值靠 TTL 自清。
 */
@Slf4j
@Service
public class RagCacheServiceImpl implements RagCacheService {

    private final RagProperties properties;
    private final VectorStore qaCacheVectorStore;
    private final RedisLockUtil redisLockUtil;
    private final ObjectMapper objectMapper;
    private final ExecutorService writeExecutor;
    private final Counter exactHitCounter;
    private final Counter semanticHitCounter;
    private final Counter missCounter;

    public RagCacheServiceImpl(RagProperties properties,
                               @Qualifier("qaCacheVectorStore") VectorStore qaCacheVectorStore,
                               RedisLockUtil redisLockUtil,
                               ObjectMapper objectMapper,
                               @Qualifier("ragCacheWriteExecutor") ExecutorService writeExecutor,
                               MeterRegistry meterRegistry) {
        this.properties = properties;
        this.qaCacheVectorStore = qaCacheVectorStore;
        this.redisLockUtil = redisLockUtil;
        this.objectMapper = objectMapper;
        this.writeExecutor = writeExecutor;
        this.exactHitCounter = meterRegistry.counter("rag_cache_hit_total", "level", "exact");
        this.semanticHitCounter = meterRegistry.counter("rag_cache_hit_total", "level", "semantic");
        this.missCounter = meterRegistry.counter("rag_cache_miss_total");
    }

    @Override
    public Optional<CacheLookup> lookup(Long userId, RagScope scope, String question) {
        if (!properties.getCache().isEnabled() || question == null || question.isBlank()) {
            return Optional.empty();
        }
        CacheEntry exact = read(exactKey(userId, scope, question));
        if (exact != null) {
            exactHitCounter.increment();
            return Optional.of(new CacheLookup(exact, 1));
        }
        CacheEntry semantic = lookupSemantic(userId, scope, question);
        if (semantic != null) {
            semanticHitCounter.increment();
            // 语义命中提升为精确命中：同问题下次 O(1) 直接读，不再消耗一次 embedding
            try {
                redisLockUtil.writeCache(exactKey(userId, scope, question), objectMapper, semantic,
                        properties.getCache().getRedisTtl());
            } catch (Exception e) {
                log.warn("语义命中提升精确缓存失败 err={}", e.getMessage());
            }
            return Optional.of(new CacheLookup(semantic, 2));
        }
        missCounter.increment();
        return Optional.empty();
    }

    private CacheEntry lookupSemantic(Long userId, RagScope scope, String question) {
        try {
            double threshold = properties.getCache().getSimilarityThreshold();
            // 库内只过滤明显无关（0.4 下限），阈值判定在代码层完成（未命中也能观测到实际分数）
            List<Document> hits = qaCacheVectorStore.similaritySearch(SearchRequest.builder()
                    .query(question)
                    .topK(1)
                    .similarityThreshold(Math.min(threshold, 0.4))
                    .filterExpression(scope.filterExpression())
                    .build());
            if (hits.isEmpty()) {
                log.debug("语义缓存查询无候选 scope={} question={}", scopeKey(scope), question);
                return null;
            }
            Document hit = hits.get(0);
            Double score = hit.getScore();
            log.debug("语义缓存查询 scope={} top1Score={} question={}", scopeKey(scope), score, question);
            if (score == null || score < threshold) {
                return null;
            }
            String redisKey = String.valueOf(hit.getMetadata().getOrDefault("redis_key", ""));
            if (redisKey.isBlank() || redisKey.equals("null")) {
                return null;
            }
            return read(redisKey);
        } catch (Exception e) {
            log.warn("语义缓存查询失败，按未命中处理 err={}", e.getMessage());
            return null;
        }
    }

    @Override
    public void storeAsync(Long userId, RagScope scope, String question, String content,
                           List<CitationVO> sources, List<CitationVO> cited) {
        if (!properties.getCache().isEnabled() || content == null || content.isBlank()) {
            return;
        }
        try {
            writeExecutor.execute(() -> store(userId, scope, question, content, sources, cited));
        } catch (Exception e) {
            log.warn("语义缓存写回任务提交失败 err={}", e.getMessage());
        }
    }

    private void store(Long userId, RagScope scope, String question, String content,
                       List<CitationVO> sources, List<CitationVO> cited) {
        try {
            Duration ttl = properties.getCache().getRedisTtl();
            CacheEntry entry = new CacheEntry(content,
                    sources == null ? List.of() : sources,
                    cited == null ? List.of() : cited);
            String valueKey = RedisKeyConstants.RAG_QA_VALUE_PREFIX + userId + ":" + UUID.randomUUID().toString().replace("-", "");
            String valueJson = objectMapper.writeValueAsString(entry);
            // 值同时写 exact key 与 value key（exact 命中零 embedding；semantic 经 Chroma redis_key 取值）
            redisLockUtil.writeCache(valueKey, objectMapper, entry, ttl);
            redisLockUtil.writeCache(exactKey(userId, scope, question), objectMapper, entry, ttl);

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("user_id", String.valueOf(userId));
            metadata.put("scope_type", scope.singleDocument() ? "doc" : "kb");
            if (scope.singleDocument()) {
                metadata.put("document_id", scope.pdfId());
            } else {
                metadata.put("knowledge_base_id", String.valueOf(scope.knowledgeBaseId()));
            }
            metadata.put("redis_key", valueKey);
            qaCacheVectorStore.add(List.of(Document.builder()
                    .id(valueKey)
                    .text(question)
                    .metadata(metadata)
                    .build()));
            log.debug("语义缓存写入完成 scope={} question={}", scopeKey(scope),
                    question.length() > 60 ? question.substring(0, 60) : question);
        } catch (Exception e) {
            log.warn("语义缓存写入失败 err={}", e.getMessage());
        }
    }

    @Override
    public void invalidate(Long userId, RagScope scope) {
        try {
            // 1. 删向量：阻断 semantic 新命中
            qaCacheVectorStore.delete(scope.filterExpression());
            // 2. 删精确 key：exact 命中不经过向量，必须按 scope 模式 SCAN 清除，否则 reindex/reparse 后仍命中陈旧答案
            String scopeType = scope.singleDocument() ? "doc" : "kb";
            Long scopeId = scope.singleDocument() ? scope.documentId() : scope.knowledgeBaseId();
            for (String key : redisLockUtil.scanKeys(RedisKeyConstants.RAG_QA_EXACT_PREFIX + userId + ":" + scopeType + ":" + scopeId + ":*")) {
                redisLockUtil.deleteCache(key);
            }
            log.info("语义缓存已失效 scope={}", scopeKey(scope));
        } catch (Exception e) {
            log.warn("语义缓存失效失败 err={}", e.getMessage());
        }
    }

    private CacheEntry read(String key) {
        try {
            String json = redisLockUtil.readCache(key);
            return json == null ? null : objectMapper.readValue(json, CacheEntry.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String scopeKey(RagScope scope) {
        return scope.singleDocument() ? "doc:" + scope.documentId() : "kb:" + scope.knowledgeBaseId();
    }

    private String exactKey(Long userId, RagScope scope, String question) {
        String scopeType = scope.singleDocument() ? "doc" : "kb";
        Long scopeId = scope.singleDocument() ? scope.documentId() : scope.knowledgeBaseId();
        return RedisKeyConstants.RAG_QA_EXACT_PREFIX + userId + ":" + scopeType + ":" + scopeId
                + ":" + md5(question);
    }

    private String md5(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("MD5 计算失败", e);
        }
    }
}
