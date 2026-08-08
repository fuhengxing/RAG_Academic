package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class RagRetrievalLog {

    private Long id;
    private Long userId;
    private Long conversationId;
    private Long userMessageId;
    private Long assistantMessageId;
    private String question;
    private String searchQuery;
    private String mode;
    private Integer bm25Hits;
    private Integer vectorHits;
    private Integer rrfHits;
    private String rerankScoresJson;
    private String finalChunksJson;
    private Integer bm25Ms;
    private Integer vectorMs;
    private Integer rerankMs;
    private Integer totalMs;
    /** RRF 融合 top1 分数（级联短路判定依据） */
    private Double rrfTop1Score;
    /** 级联短路跳过重排 */
    private Boolean cascadeSkipped;
    /** 首条 delta 延迟（ms） */
    private Integer ttftMs;
    /** 语义缓存命中（0=未命中走完整检索，1=exact 命中，2=semantic 命中） */
    private Integer cacheHit;
    private LocalDateTime createdTime;
}
