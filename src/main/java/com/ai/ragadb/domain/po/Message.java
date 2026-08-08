package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class Message {

    private Long id;

    private Long userId;

    private Long conversationId;

    /** user/assistant */
    private String role;

    private String content;

    /** 本条回复的引用来源 JSON 快照 */
    private String sourcesJson;

    private LocalDateTime createdTime;
}
