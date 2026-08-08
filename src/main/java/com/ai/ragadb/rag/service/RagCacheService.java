package com.ai.ragadb.rag.service;

import com.ai.ragadb.domain.vo.CitationVO;
import com.ai.ragadb.rag.service.RagRetrievalService.RagScope;

import java.util.List;
import java.util.Optional;

/**
 * 语义缓存：相同/近似问题直接返回缓存答案（含完整引用），命中时跳过改写/检索/重排/LLM 生成。
 * 双级查找：exact（Redis md5 精确 key）→ semantic（Chroma 问题向量相似度 + Redis 答案值）。
 */
public interface RagCacheService {

    /** 缓存答案条目：全文 + 完整引用来源（重建 SSE sources 事件） + 实际引用子集（引用持久化） */
    record CacheEntry(String content, List<CitationVO> sources, List<CitationVO> cited) {
    }

    /** 缓存命中结果：条目 + 命中等级（1=exact，2=semantic，与 rag_retrieval_log.cache_hit 一致） */
    record CacheLookup(CacheEntry entry, int level) {
    }

    /** 双级查找缓存答案；未命中返回 empty */
    Optional<CacheLookup> lookup(Long userId, RagScope scope, String question);

    /** 异步写回缓存（不阻塞 SSE 响应），内部 try/catch 保证失败不影响主流程 */
    void storeAsync(Long userId, RagScope scope, String question, String content,
                    List<CitationVO> sources, List<CitationVO> cited);

    /** 按检索范围失效缓存（文献重解析/删除/重建向量时调用）；Redis 精确 key 同步按 scope 清除 */
    void invalidate(Long userId, RagScope scope);
}
