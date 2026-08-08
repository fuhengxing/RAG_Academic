package com.ai.ragadb.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建会话：knowledgeBaseId 与 documentId 二选一
 */
@Data
public class ConversationCreateDTO {

    private Long knowledgeBaseId;

    private Long documentId;

    @NotBlank(message = "会话标题不能为空")
    @Size(max = 200, message = "会话标题长度不能超过200")
    private String title;
}
