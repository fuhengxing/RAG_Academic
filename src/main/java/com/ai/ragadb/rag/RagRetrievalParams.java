package com.ai.ragadb.rag;

import com.ai.ragadb.rag.config.RagProperties;

/**
 * 单次检索的参数快照（从 RagProperties 拷贝），支持评测时的 A/B 覆盖。
 * 传 null 表示使用全局默认配置。
 */
public record RagRetrievalParams(boolean rewriteEnabled,
                                 boolean dualLanguage,
                                 boolean bm25Enabled,
                                 int bm25TopK,
                                 int vectorTopK,
                                 double vectorThreshold,
                                 int fusionK,
                                 int fusionTopK,
                                 boolean rerankEnabled,
                                 int rerankTopN,
                                 boolean cascadeEnabled,
                                 double cascadeRrfThreshold) {

    public static RagRetrievalParams from(RagProperties p) {
        return new RagRetrievalParams(
                p.getRewrite().isEnabled(),
                p.getRewrite().isDualLanguage(),
                p.getBm25().isEnabled(),
                p.getBm25().getTopK(),
                p.getVector().getTopK(),
                p.getVector().getThreshold(),
                p.getFusion().getK(),
                p.getFusion().getTopK(),
                p.getRerank().isEnabled(),
                p.getRerank().getTopN(),
                p.getCascade().isEnabled(),
                p.getCascade().getRrfScoreThreshold());
    }

    public RagRetrievalParams withRewriteEnabled(boolean v) {
        return new RagRetrievalParams(v, dualLanguage, bm25Enabled, bm25TopK, vectorTopK, vectorThreshold, fusionK, fusionTopK, rerankEnabled, rerankTopN, cascadeEnabled, cascadeRrfThreshold);
    }

    public RagRetrievalParams withDualLanguage(boolean v) {
        return new RagRetrievalParams(rewriteEnabled, v, bm25Enabled, bm25TopK, vectorTopK, vectorThreshold, fusionK, fusionTopK, rerankEnabled, rerankTopN, cascadeEnabled, cascadeRrfThreshold);
    }

    public RagRetrievalParams withBm25Enabled(boolean v) {
        return new RagRetrievalParams(rewriteEnabled, dualLanguage, v, bm25TopK, vectorTopK, vectorThreshold, fusionK, fusionTopK, rerankEnabled, rerankTopN, cascadeEnabled, cascadeRrfThreshold);
    }

    public RagRetrievalParams withFusionTopK(int v) {
        return new RagRetrievalParams(rewriteEnabled, dualLanguage, bm25Enabled, bm25TopK, vectorTopK, vectorThreshold, fusionK, v, rerankEnabled, rerankTopN, cascadeEnabled, cascadeRrfThreshold);
    }

    public RagRetrievalParams withRerankEnabled(boolean v) {
        return new RagRetrievalParams(rewriteEnabled, dualLanguage, bm25Enabled, bm25TopK, vectorTopK, vectorThreshold, fusionK, fusionTopK, v, rerankTopN, cascadeEnabled, cascadeRrfThreshold);
    }

    public RagRetrievalParams withRerankTopN(int v) {
        return new RagRetrievalParams(rewriteEnabled, dualLanguage, bm25Enabled, bm25TopK, vectorTopK, vectorThreshold, fusionK, fusionTopK, rerankEnabled, v, cascadeEnabled, cascadeRrfThreshold);
    }

    public RagRetrievalParams withCascadeEnabled(boolean v) {
        return new RagRetrievalParams(rewriteEnabled, dualLanguage, bm25Enabled, bm25TopK, vectorTopK, vectorThreshold, fusionK, fusionTopK, rerankEnabled, rerankTopN, v, cascadeRrfThreshold);
    }
}
