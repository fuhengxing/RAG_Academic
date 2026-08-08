package com.ai.ragadb.domain.query;

import lombok.Data;

@Data
public class DocumentQuery {

    /** 标题/文件名关键字 */
    private String keyword;

    /** 状态过滤 PROCESSING/REVIEW_REQUIRED/READY/FAILED */
    private String status;

    private Integer page = 1;

    private Integer size = 20;
}
