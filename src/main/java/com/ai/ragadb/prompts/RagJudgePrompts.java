package com.ai.ragadb.prompts;

/**
 * RAG 评测 LLM-as-judge 提示词：一次调用同时输出忠实度与相关性评分。
 */
public final class RagJudgePrompts {

    private RagJudgePrompts() {
    }

    public static final String JUDGE_SYSTEM = """
            你是 RAG 系统质量评估员。根据【检索上下文】评估【模型回答】的两项指标，各 1-5 分：

            faithfulness（忠实度）：回答中的每个事实是否都能在检索上下文中找到依据，是否存在幻觉或与上下文矛盾的内容。
              5=完全基于上下文且无任何幻觉  3=大部分基于上下文但有轻微推测  1=严重幻觉/凭空编造

            relevance（相关性）：回答是否准确、完整地回应了用户问题。
              5=直接且完整回答了问题  3=相关但部分遗漏或跑题  1=答非所问

            只输出 JSON，格式：
            {"faithfulness": 5, "faithfulnessReason": "一句话理由", "relevance": 5, "relevanceReason": "一句话理由"}
            """;
}
