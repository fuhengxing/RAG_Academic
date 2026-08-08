package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class Document {

    private Long id;

    /** 所属用户 */
    private Long userId;

    /** 所属知识库 */
    private Long knowledgeBaseId;

    /** PDF UUID：文件名 + 向量docId前缀 */
    private String pdfId;

    /** 原始文件名 */
    private String originalName;

    /** 文件保存路径 uploads/{userId}/{pdfId}.pdf */

    /** OpenDataLoader 生成的 Markdown 文件路径 uploads/{userId}/{pdfId}.md */
    private String mdPath;
    private String storagePath;

    /** 处理状态 PROCESSING/REVIEW_REQUIRED/INDEXING/READY/FAILED */
    private String status;

    /** 切块数量 */
    private Integer chunkCount;

    /** 处理失败时的错误信息 */
    private String errorMessage;

    /** LLM 抽取/人工编辑的元数据 */
    private String title;
    private String authors;
    private String abstractContent;
    private String keywords;
    private String journal;
    private Integer publicationYear;
    private String tags;

    /** LLM/FILENAME/MANUAL */
    private String metadataSource;

    private LocalDateTime indexedTime;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
