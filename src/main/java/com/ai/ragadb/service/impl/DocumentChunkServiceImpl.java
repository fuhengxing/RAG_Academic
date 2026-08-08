package com.ai.ragadb.service.impl;

import com.ai.ragadb.async.DocumentVectorService;
import com.ai.ragadb.constants.DocumentChunkStatus;
import com.ai.ragadb.constants.DocumentStatus;
import com.ai.ragadb.constants.RedisKeyConstants;
import com.ai.ragadb.domain.dto.ChunkCreateDTO;
import com.ai.ragadb.domain.dto.ChunkUpdateDTO;
import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.po.DocumentChunk;
import com.ai.ragadb.mapper.DocumentChunkMapper;
import com.ai.ragadb.mapper.DocumentMapper;
import com.ai.ragadb.rag.service.Bm25SearchService;
import com.ai.ragadb.service.DocumentChunkService;
import com.ai.ragadb.service.DocumentService;
import com.ai.ragadb.utils.JsonUtils;
import com.ai.ragadb.utils.RedisLockUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DocumentChunkServiceImpl implements DocumentChunkService {

    private final DocumentChunkMapper documentChunkMapper;
    private final DocumentMapper documentMapper;
    private final DocumentService documentService;
    private final DocumentVectorService documentVectorService;
    private final RedisLockUtil redisLockUtil;
    private final Bm25SearchService bm25SearchService;

    @Transactional
    @Override
    public void addChunk(Long userId, Long docId, ChunkCreateDTO dto) {
        Document doc = documentService.requireOwned(userId, docId);
        if (!DocumentStatus.REVIEW_REQUIRED.equals(doc.getStatus())
                && !DocumentStatus.READY.equals(doc.getStatus())) {
            throw new RuntimeException("当前文献状态不允许新增切块, 状态:" + doc.getStatus());
        }

        int insertIndex;
        if (dto.getAfterChunkId() == null) {
            insertIndex = 0;
        } else {
            DocumentChunk afterChunk = documentChunkMapper.selectById(dto.getAfterChunkId());
            if (afterChunk == null || !afterChunk.getDocumentId().equals(docId)) {
                throw new RuntimeException("插入位置切块不存在");
            }
            insertIndex = afterChunk.getChunkIndex() + 1;
        }

        documentChunkMapper.increaseChunkIndexFrom(docId, insertIndex);

        Boolean enabled = dto.getEnabled() == null ? Boolean.TRUE : dto.getEnabled();
        String status = Boolean.FALSE.equals(enabled)
                ? DocumentChunkStatus.DISABLED : DocumentChunkStatus.EDITED;

        documentChunkMapper.insert(new DocumentChunk()
                .setUserId(userId)
                .setKnowledgeBaseId(doc.getKnowledgeBaseId())
                .setDocumentId(docId)
                .setChunkIndex(insertIndex)
                .setPageNumber(null)
                .setOriginalContent(dto.getContent())
                .setContent(dto.getContent())
                .setEnabled(enabled)
                .setStatus(status));

        int count = documentChunkMapper.countByDocumentId(docId);
        documentMapper.updateChunkCount(doc.getPdfId(), count);
        evictStatusCache(doc.getPdfId());
        bm25SearchService.evict(doc.getKnowledgeBaseId());
    }

    @Override
    public void updateChunk(Long userId, Long chunkId, ChunkUpdateDTO dto) {
        DocumentChunk chunk = requireChunkOwned(userId, chunkId);
        Document doc = documentMapper.selectById(chunk.getDocumentId());
        if (DocumentStatus.INDEXING.equals(doc.getStatus())) {
            throw new RuntimeException("文献正在写入向量库，暂不支持修改切块");
        }
        String status = Boolean.FALSE.equals(dto.getEnabled())
                ? DocumentChunkStatus.DISABLED : DocumentChunkStatus.EDITED;
        String metadataJson = dto.getMetadata() != null ? JsonUtils.write(dto.getMetadata()) : null;
        documentChunkMapper.updateContentAndEnabled(
                chunkId, dto.getContent(), dto.getEnabled(), status,
                dto.getPageNumber() != null ? dto.getPageNumber() : chunk.getPageNumber(),
                dto.getSectionPath() != null ? dto.getSectionPath() : chunk.getSectionPath(),
                metadataJson);
        evictStatusCache(doc.getPdfId());
        bm25SearchService.evict(doc.getKnowledgeBaseId());
    }

    @Override
    public void deleteChunk(Long userId, Long chunkId) {
        DocumentChunk chunk = requireChunkOwned(userId, chunkId);
        Document doc = documentMapper.selectById(chunk.getDocumentId());
        if (DocumentStatus.INDEXING.equals(doc.getStatus())) {
            throw new RuntimeException("文献正在写入向量库，暂不支持删除切块");
        }
        if (chunk.getVectorDocId() != null && !chunk.getVectorDocId().isBlank()) {
            documentVectorService.deleteVectorDoc(chunk.getVectorDocId());
        }
        documentChunkMapper.deleteById(chunkId);
        int count = documentChunkMapper.countByDocumentId(chunk.getDocumentId());
        documentMapper.updateChunkCount(doc.getPdfId(), count);
        evictStatusCache(doc.getPdfId());
        bm25SearchService.evict(doc.getKnowledgeBaseId());
    }

    private DocumentChunk requireChunkOwned(Long userId, Long chunkId) {
        DocumentChunk chunk = documentChunkMapper.selectById(chunkId);
        if (chunk == null || !chunk.getUserId().equals(userId)) {
            throw new RuntimeException("切块不存在");
        }
        return chunk;
    }

    private void evictStatusCache(String pdfId) {
        if (pdfId == null || pdfId.isBlank()) {
            return;
        }
        redisLockUtil.deleteCache(RedisKeyConstants.DOC_STATUS_KEY_PREFIX + pdfId);
    }
}
