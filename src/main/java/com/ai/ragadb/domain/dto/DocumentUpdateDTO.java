package com.ai.ragadb.domain.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 文献元数据更新（人工编辑 / 展示用）
 */
@Data
public class DocumentUpdateDTO {

    @Size(max = 500, message = "标题长度不能超过500")
    private String title;

    private List<String> authors;

    private String abstractContent;

    private List<String> keywords;

    @Size(max = 255, message = "期刊名称长度不能超过255")
    private String journal;

    private Integer publicationYear;

    private List<String> tags;
}
