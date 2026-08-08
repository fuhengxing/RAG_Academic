package com.ai.ragadb.constants;

/**
 * 文档处理状态机
 * PROCESSING(解析中) → REVIEW_REQUIRED(待人工审核) → INDEXING(索引中) → READY(就绪) | FAILED(失败)
 */
public class DocumentStatus {

    public static final String PROCESSING = "PROCESSING";

    public static final String REVIEW_REQUIRED = "REVIEW_REQUIRED";

    public static final String INDEXING = "INDEXING";

    public static final String READY = "READY";

    public static final String FAILED = "FAILED";
}
