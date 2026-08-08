package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 回答中的引用来源
 */
@Data
@Accessors(chain = true)
public class CitationVO {

    /** 答案中的 [n] 编号 */
    private Integer index;

    /** 文献数据库主键 */
    private Long documentId;

    /** 文献 PDF UUID */
    private String pdfId;

    private Long chunkId;

    private String documentName;

    private Integer pageNumber;

    /** 所属章节路径 */
    private String sectionPath;

    private String snippet;
}
