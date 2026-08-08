package com.ai.ragadb.rag.service;

import java.util.List;

/**
 * 交叉编码器重排（llama.cpp llama-server 上的 qwen3-reranker）。
 * 任何失败返回空列表，由调用方降级为按融合分数排序。
 */
public interface RerankService {

    /**
     * 对候选文档按与 query 的相关性打分并降序返回。
     *
     * @param query      查询文本（改写后的）
     * @param documents  候选文档文本（顺序即输入下标）
     * @param topN       返回前 N 个结果
     * @return 分数降序的 (输入下标, 分数) 列表；失败/不可用时为空
     */
    List<Scored> rerank(String query, List<String> documents, int topN);

    record Scored(int index, double score) {
    }
}
