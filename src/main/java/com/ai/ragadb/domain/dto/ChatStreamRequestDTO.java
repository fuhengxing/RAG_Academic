package com.ai.ragadb.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ChatStreamRequestDTO {

    @NotNull(message = "conversationId不能为空")
    private Long conversationId;

    @NotBlank(message = "提问内容不能为空")
    @Size(max = 2000, message = "提问内容长度不能超过2000")
    private String content;
}
