package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class MessageCitation {

    private Long id;

    private Long userId;

    private Long messageId;

    private Long documentId;

    private Long chunkId;

    /** 答案中的 [n] 编号 */
    private Integer citationIndex;

    private String documentName;

    private Integer pageNumber;

    /** 引用来源章节路径 */
    private String sectionPath;

    private String snippet;

    private LocalDateTime createdTime;
}
