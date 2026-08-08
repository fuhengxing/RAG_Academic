package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class DocumentChunk {

    private Long id;

    private Long userId;

    private Long knowledgeBaseId;

    private Long documentId;

    /** 切块序号，从0开始 */
    private Integer chunkIndex;

    /** 来源页码（1-based） */
    private Integer pageNumber;

    /** 所属章节路径（从 markdown 标题层级生成），如 "第一章 > 2.2" */
    private String sectionPath;

    /** 原始切块内容 */
    private String originalContent;

    /** 用户可编辑的切块内容 */
    private String content;

    /** 可编辑的切块元数据 JSON（备注/标签等） */
    private String metadataJson;

    /** 是否启用（只有启用的切块会写入向量库） */
    private Boolean enabled;

    /** PENDING_REVIEW/EDITED/DISABLED/INDEXED */
    private String status;

    /** 向量库文档id = {pdfId}_{chunkId} */
    private String vectorDocId;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
