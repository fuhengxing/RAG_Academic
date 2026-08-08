package com.ai.ragadb.service;

import com.ai.ragadb.domain.dto.KnowledgeBaseCreateDTO;
import com.ai.ragadb.domain.dto.KnowledgeBaseUpdateDTO;
import com.ai.ragadb.domain.vo.KnowledgeBaseVO;

import java.util.List;

public interface KnowledgeBaseService {

    List<KnowledgeBaseVO> list(Long userId);

    KnowledgeBaseVO create(Long userId, KnowledgeBaseCreateDTO dto);

    KnowledgeBaseVO get(Long userId, Long kbId);

    void update(Long userId, Long kbId, KnowledgeBaseUpdateDTO dto);

    /** 级联删除：先删向量 → 磁盘文件 → 数据库行 */
    void delete(Long userId, Long kbId);
}
