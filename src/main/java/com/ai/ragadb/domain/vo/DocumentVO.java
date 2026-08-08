package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Accessors(chain = true)
public class DocumentVO {

    private Long id;

    private Long knowledgeBaseId;

    /** PDF UUID（文件标识） */
    private String pdfId;

    private String originalName;

    private String title;

    private List<String> authors;

    private String abstractContent;

    private List<String> keywords;

    private String journal;

    private Integer publicationYear;

    private List<String> tags;

    private String status;

    private Integer chunkCount;

    private String errorMessage;

    /** LLM/FILENAME/MANUAL */
    private String metadataSource;

    private LocalDateTime indexedTime;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
