package com.ai.ragadb.rag.model;

import lombok.Data;

/**
 * BM25 语料行：document_chunk JOIN document（仅 READY 文献的 enabled 切块），
 * 附带文献级字段，命中后可直接组装引用来源。
 */
@Data
public class Bm25DocChunk {

    private Long chunkId;

    private Long documentId;

    private String pdfId;

    private String documentName;

    private Integer pageNumber;

    private String sectionPath;

    private String content;
}
