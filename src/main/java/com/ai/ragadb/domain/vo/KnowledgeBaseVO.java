package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class KnowledgeBaseVO {

    private Long id;

    private String name;

    private String description;

    /** 文献数量 */
    private Integer documentCount;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
