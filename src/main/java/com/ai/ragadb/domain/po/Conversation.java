package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class Conversation {

    private Long id;

    private Long userId;

    /** 知识库范围会话（与 documentId 互斥） */
    private Long knowledgeBaseId;

    /** 单文档范围会话（与 knowledgeBaseId 互斥） */
    private Long documentId;

    private String title;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
