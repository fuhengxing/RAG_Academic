package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class DocumentStatusVO {

    private String pdfId;

    private String status;

    private Integer chunkCount;

    private String errorMessage;

    private LocalDateTime indexedTime;
}
