package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class KnowledgeBase {

    private Long id;

    /** 所属用户 */
    private Long userId;

    /** 知识库名称 */
    private String name;

    /** 描述 */
    private String description;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
