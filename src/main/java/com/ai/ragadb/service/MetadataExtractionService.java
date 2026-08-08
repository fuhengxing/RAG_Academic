package com.ai.ragadb.service;

import com.ai.ragadb.domain.vo.DocumentVO;

public interface MetadataExtractionService {

    /**
     * 用 LLM 从文献首页文本抽取元数据并落库
     *
     * @return 更新后的文献信息
     */
    DocumentVO extract(Long userId, Long docId);
}
