package com.ai.ragadb.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

@Data
@AllArgsConstructor
public class PageVO<T> {

    private List<T> records;

    private long total;

    private Integer page;

    private Integer size;
}
