package com.ai.ragadb.rag.service;

import com.ai.ragadb.rag.RagRetrievalParams;
import org.springframework.ai.chat.messages.Message;

import java.util.List;

/**
 * RAG 检索门面：查询改写 → BM25 + 向量双路 → RRF 融合去重 → 交叉编码器重排。
 * ChatStreamServiceImpl 的唯一新增检索依赖。
 */
public interface RagRetrievalService {

    /**
     * 使用全局默认配置执行混合检索。
     *
     * @param userId 用户 id
     * @param conversationId 会话 id（仅用于日志）
     * @param scope  检索范围（单文档或知识库）
     * @param question 用户问题原文（回答仍用原文，改写仅用于检索）
     * @param history  最近对话历史（用于改写指代消解）
     * @return 检索结果；双路检索均失败时抛出异常
     */
    RagRetrievalResult retrieve(Long userId, Long conversationId, RagScope scope,
                                String question, List<Message> history);

    /**
     * 带参数覆盖的检索（评测 A/B 用）。override 为 null 时等同默认配置。
     */
    RagRetrievalResult retrieve(Long userId, Long conversationId, RagScope scope,
                                String question, List<Message> history, RagRetrievalParams override);

    record RagScope(boolean singleDocument, Long knowledgeBaseId, Long documentId,
                    String pdfId, String filterExpression) {
    }

    /** 重排后（或降级按融合分数）进入 LLM 上下文的最终候选 */
    record RagRetrievalResult(List<ScoredChunk> chunks, String searchQuery, String mode,
                              RetrievalDiagnostics diagnostics) {

        /** 兼容旧调用：无诊断的构造 */
        public RagRetrievalResult(List<ScoredChunk> chunks, String searchQuery, String mode) {
            this(chunks, searchQuery, mode, null);
        }
    }

    /** 单次检索的完整诊断信息（可观测性持久化用） */
    record RetrievalDiagnostics(boolean rewritten,
                                List<Long> bm25ChunkIds,
                                List<Long> vectorChunkIds,
                                List<Long> rrfChunkIds,
                                List<RerankScore> rerankScores,
                                long bm25Ms,
                                long vectorMs,
                                long rerankMs,
                                long totalMs,
                                Double rrfTop1Score,
                                boolean cascadeSkipped) {

        public record RerankScore(Long chunkId, double score) {
        }
    }

    /** 统一候选块：字段与 CitationVO 组装输入一一对应 */
    record ScoredChunk(Long chunkId, String pdfId, String documentName, Integer pageNumber,
                       String sectionPath, String content) {
    }
}
