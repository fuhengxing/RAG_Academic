package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class ConversationVO {

    private Long id;

    /** 知识库范围会话 */
    private Long knowledgeBaseId;

    /** 单文档范围会话 */
    private Long documentId;

    private String title;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
