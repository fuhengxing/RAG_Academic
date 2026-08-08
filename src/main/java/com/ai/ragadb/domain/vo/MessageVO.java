package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Accessors(chain = true)
public class MessageVO {

    private Long id;

    /** user/assistant */
    private String role;

    private String content;

    /** 引用来源快照 */
    private List<CitationVO> sources;

    private LocalDateTime createdTime;
}
