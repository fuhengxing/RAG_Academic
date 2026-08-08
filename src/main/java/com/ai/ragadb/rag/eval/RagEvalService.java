package com.ai.ragadb.rag.eval;

import com.ai.ragadb.rag.eval.RagEvalModel.EvalReport;
import com.ai.ragadb.rag.eval.RagEvalModel.EvalRequest;

import java.util.List;

/**
 * RAG 评测：golden 数据集跑检索指标（Recall@K/MRR/Precision@K）与
 * LLM-as-judge 答案指标（忠实度/相关性），支持 A/B 配置对比。
 */
public interface RagEvalService {

    /** 每组配置返回一份报告（configs 为空时只跑一组当前配置） */
    List<EvalReport> run(Long userId, EvalRequest request);
}
