package com.ai.ragadb.rag.service;

import com.ai.ragadb.rag.model.Bm25DocChunk;

import java.util.List;

/**
 * BM25 关键词检索。索引按知识库（kbId）内存驻留、懒加载构建，
 * 切块增删改时由写路径调用 {@link #evict} 失效。
 */
public interface Bm25SearchService {

    /**
     * 在指定知识库内检索。
     *
     * @param kbId  知识库 id
     * @param docId 单文档范围过滤（可为 null 表示整个知识库）
     * @param query 查询文本（原始或改写后的）
     * @param topK  返回条数
     * @return 按 BM25 分数降序的命中列表（分数 0 的已过滤）
     */
    List<Bm25Hit> search(Long kbId, Long docId, String query, int topK);

    /** 使知识库的 BM25 索引失效（切块增删改后调用） */
    void evict(Long kbId);

    record Bm25Hit(Bm25DocChunk chunk, double score) {
    }
}
