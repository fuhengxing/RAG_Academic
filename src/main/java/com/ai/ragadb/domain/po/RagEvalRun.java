package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class RagEvalRun {

    private Long id;
    private String datasetName;
    private String configKey;
    private Integer questionCount;
    private BigDecimal recallAtK;
    private BigDecimal mrr;
    private BigDecimal precisionAtK;
    private BigDecimal avgFaithfulness;
    private BigDecimal avgRelevance;
    private Long totalLatencyMs;
    private String detailJson;
    private LocalDateTime createdTime;
}
