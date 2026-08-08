package com.ai.ragadb.domain.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.Map;

@Data
public class ChunkUpdateDTO {

    @NotBlank(message = "切块内容不能为空")
    private String content;

    private Boolean enabled;

    /** 可编辑的来源页码 */
    private Integer pageNumber;

    /** 可编辑的章节路径（如 "第一章 > 2.2"） */
    private String sectionPath;

    /** 可编辑的切块元数据（备注/标签等），null 表示不修改 */
    private Map<String, Object> metadata;
}
