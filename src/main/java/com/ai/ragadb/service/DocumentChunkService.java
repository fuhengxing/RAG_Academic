package com.ai.ragadb.service;

import com.ai.ragadb.domain.dto.ChunkCreateDTO;
import com.ai.ragadb.domain.dto.ChunkUpdateDTO;

public interface DocumentChunkService {

    /** 在指定位置新增切块（afterChunkId 为空则插入最前） */
    void addChunk(Long userId, Long docId, ChunkCreateDTO dto);

    void updateChunk(Long userId, Long chunkId, ChunkUpdateDTO dto);

    void deleteChunk(Long userId, Long chunkId);
}
