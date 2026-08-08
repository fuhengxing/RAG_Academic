package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Accessors(chain = true)
public class ChunkVO {

    private Long id;

    private Long documentId;

    private Integer chunkIndex;

    private Integer pageNumber;

    /** 所属章节路径 */
    private String sectionPath;

    private String originalContent;

    private String content;

    /** 可编辑的切块元数据（备注/标签等） */
    private Map<String, Object> metadata;

    private Boolean enabled;

    private String status;

    private String vectorDocId;

    private LocalDateTime createdTime;
}
