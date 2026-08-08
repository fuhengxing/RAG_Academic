package com.ai.ragadb.constants;

public class RedisKeyConstants {

    /** 文档处理状态缓存key前缀，完整key格式：doc:status:{pdfId} */
    public static final String DOC_STATUS_KEY_PREFIX = "doc:status:";

    /** 文档写入/重建/删除/重新解析的互斥锁前缀（Redisson RLock），完整key格式：lock:doc:index:{pdfId} */
    public static final String DOC_INDEX_LOCK_PREFIX = "lock:doc:index:";

    /** 删除知识库的防重复提交锁前缀，完整key格式：lock:kb:delete:{kbId} */
    public static final String KB_DELETE_LOCK_PREFIX = "lock:kb:delete:";

    /** access token 黑名单前缀，完整key格式：jwt:blacklist:{jti} */
    public static final String JWT_BLACKLIST_PREFIX = "jwt:blacklist:";

    /** 查询改写结果缓存前缀，完整key格式：rag:rewrite:{userId}:{md5(query|history)} */
    public static final String RAG_REWRITE_PREFIX = "rag:rewrite:";

    /** 语义缓存 exact 命中前缀，完整key格式：rag:qa:exact:{userId}:{scopeType}:{scopeId}:{md5(question)} */
    public static final String RAG_QA_EXACT_PREFIX = "rag:qa:exact:";

    /** 语义缓存答案值前缀，完整key格式：rag:qa:v:{userId}:{uuid}（同时作为 Chroma 缓存向量的文档 id） */
    public static final String RAG_QA_VALUE_PREFIX = "rag:qa:v:";
}
