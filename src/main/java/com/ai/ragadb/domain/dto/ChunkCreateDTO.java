package com.ai.ragadb.domain.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ChunkCreateDTO {

    /** 插入到该切块之后；为空表示插入到最前 */
    private Long afterChunkId;

    @NotBlank(message = "切块内容不能为空")
    private String content;

    private Boolean enabled;
}
