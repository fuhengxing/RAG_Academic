package com.ai.ragadb.rag.eval;

import java.util.List;

/**
 * 评测数据集与请求的 DTO（Jackson record 反序列化）。
 */
public final class RagEvalModel {

    private RagEvalModel() {
    }

    /** golden 数据集文件结构 */
    public record EvalDataset(String name, Scope scope, List<Case> cases) {
    }

    public record Scope(String type, Long documentId, Long knowledgeBaseId) {
    }

    public record Case(String id, String question, List<HistoryItem> history, Expected expected) {
    }

    public record HistoryItem(String role, String content) {
    }

    /**
     * 期望标注：keywords（命中块需包含全部关键词）与 chunkIds（精确块 id）任选其一。
     */
    public record Expected(List<String> keywords, List<Long> chunkIds) {
    }

    /** 评测请求：configs 为空时默认跑一组当前配置；start/end 可切片跑（null 表示跑全部），用于长数据集分批评测 */
    public record EvalRequest(List<ConfigOverride> configs, Boolean evaluateAnswer, String datasetName,
                              Integer start, Integer end) {
    }

    /** 单组 A/B 配置覆盖（null 字段表示沿用当前配置） */
    public record ConfigOverride(String key, Boolean rewriteEnabled, Boolean dualLanguage, Boolean bm25Enabled,
                                 Boolean rerankEnabled, Integer rerankTopN, Integer fusionTopK,
                                 Boolean cascadeEnabled) {
    }

    /** 单例评测结果（含检索与答案侧指标） */
    public record CaseResult(String caseId,
                             String question,
                             boolean hit,
                             int firstHitRank,
                             Double recallK,
                             Double mrr,
                             Double precisionK,
                             Integer faithfulness,
                             Integer relevance,
                             String mode,
                             List<Long> finalChunkIds,
                             List<RerankScoreItem> rerankScores,
                             Long totalMs) {
    }

    public record RerankScoreItem(Long chunkId, double score) {
    }

    /** 汇总报告（响应返回，同时落 rag_eval_run 表） */
    public record EvalReport(String datasetName,
                             String configKey,
                             int questionCount,
                             Double recallK,
                             Double mrr,
                             Double precisionK,
                             Double avgFaithfulness,
                             Double avgRelevance,
                             Long totalLatencyMs,
                             List<CaseResult> details) {
    }
}
