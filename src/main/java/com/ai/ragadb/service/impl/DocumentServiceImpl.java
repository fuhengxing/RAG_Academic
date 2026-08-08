package com.ai.ragadb.service.impl;

import com.ai.ragadb.async.DocumentVectorService;
import com.ai.ragadb.constants.DocumentStatus;
import com.ai.ragadb.constants.MetadataSource;
import com.ai.ragadb.constants.RedisKeyConstants;
import com.ai.ragadb.domain.dto.DocumentUpdateDTO;
import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.po.DocumentChunk;
import com.ai.ragadb.domain.query.DocumentQuery;
import com.ai.ragadb.domain.vo.ChunkVO;
import com.ai.ragadb.domain.vo.DocumentStatusVO;
import com.ai.ragadb.domain.vo.DocumentVO;
import com.ai.ragadb.domain.vo.PageVO;
import com.ai.ragadb.mapper.ConversationMapper;
import com.ai.ragadb.mapper.DocumentChunkMapper;
import com.ai.ragadb.mapper.DocumentMapper;
import com.ai.ragadb.mapper.MessageCitationMapper;
import com.ai.ragadb.mapper.MessageMapper;
import com.ai.ragadb.rag.service.RagCacheService;
import com.ai.ragadb.rag.service.RagRetrievalService;
import com.ai.ragadb.service.DocumentService;
import com.ai.ragadb.service.FileStorageService;
import com.ai.ragadb.utils.JsonUtils;
import com.ai.ragadb.utils.RedisLockUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentServiceImpl implements DocumentService {

    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper documentChunkMapper;
    private final com.ai.ragadb.mapper.KnowledgeBaseMapper knowledgeBaseMapper;
    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final MessageCitationMapper messageCitationMapper;
    private final FileStorageService fileStorageService;
    private final DocumentVectorService documentVectorService;
    private final RedisLockUtil redisLockUtil;
    private final RagCacheService ragCacheService;
    private final ObjectMapper objectMapper;

    @Override
    public DocumentVO upload(Long userId, Long kbId, MultipartFile file) {
        com.ai.ragadb.domain.po.KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null || !kb.getUserId().equals(userId)) {
            throw new RuntimeException("知识库不存在");
        }
        if (file == null || file.isEmpty()) {
            throw new RuntimeException("上传文件为空");
        }
        if (!Objects.equals(file.getContentType(), "application/pdf")) {
            throw new RuntimeException("只能上传PDF文件");
        }
        String originalName = file.getOriginalFilename();
        String pdfId = UUID.randomUUID().toString().replace("-", "");
        String suffix = originalName != null && originalName.contains(".")
                ? originalName.substring(originalName.lastIndexOf(".")) : ".pdf";
        Path storagePath;
        try {
            storagePath = fileStorageService.save(userId, pdfId, suffix, file.getInputStream());
        } catch (Exception e) {
            throw new RuntimeException("文件保存失败");
        }

        Document doc = new Document()
                .setUserId(userId)
                .setKnowledgeBaseId(kbId)
                .setPdfId(pdfId)
                .setOriginalName(originalName)
                .setStoragePath(storagePath.toString())
                .setStatus(DocumentStatus.PROCESSING)
                .setChunkCount(0)
                .setTitle(stripExtension(originalName))
                .setMetadataSource(MetadataSource.FILENAME);
        documentMapper.insert(doc);

        documentVectorService.prepareChunksAsync(userId, kbId, doc.getId(), pdfId, storagePath);
        return toVO(doc);
    }

    @Override
    public PageVO<DocumentVO> list(Long userId, Long kbId, DocumentQuery query) {
        int page = query.getPage() == null || query.getPage() < 1 ? 1 : query.getPage();
        int size = query.getSize() == null || query.getSize() < 1 ? 20 : Math.min(query.getSize(), 100);
        query.setPage(page);
        query.setSize(size);
        long total = documentMapper.countPage(userId, kbId, query);
        int offset = (page - 1) * size;
        List<DocumentVO> records = new ArrayList<>();
        for (Document doc : documentMapper.selectPage(userId, kbId, query, offset)) {
            records.add(toVO(doc));
        }
        return new PageVO<>(records, total, page, size);
    }

    @Override
    public DocumentVO getDetail(Long userId, Long docId) {
        return toVO(requireOwned(userId, docId));
    }

    @Override
    public void updateMetadata(Long userId, Long docId, DocumentUpdateDTO dto) {
        Document doc = requireOwned(userId, docId);
        documentMapper.updateMetadataManual(
                docId,
                dto.getTitle() != null && !dto.getTitle().isBlank() ? dto.getTitle() : stripExtension(doc.getOriginalName()),
                dto.getAuthors() != null ? JsonUtils.write(dto.getAuthors()) : JsonUtils.write(List.of()),
                dto.getAbstractContent(),
                dto.getKeywords() != null ? JsonUtils.write(dto.getKeywords()) : JsonUtils.write(List.of()),
                dto.getJournal(),
                dto.getPublicationYear(),
                dto.getTags() != null ? String.join(",", dto.getTags()) : null,
                MetadataSource.MANUAL);
    }

    @Override
    public void reparse(Long userId, Long docId) {
        Document doc = requireOwned(userId, docId);
        String lockKey = RedisKeyConstants.DOC_INDEX_LOCK_PREFIX + doc.getPdfId();
        if (!redisLockUtil.tryLock(lockKey)) {
            throw new RuntimeException("文献正在写入向量库，请稍后重试");
        }
        try {
            Path file = Path.of(doc.getStoragePath());
            if (!Files.exists(file)) {
                throw new RuntimeException("文献文件不存在，无法重新解析");
            }
            // 0. 旧内容即将被替换，失效语义缓存（基于旧切块的缓存答案）
            invalidateDocCache(doc);
            // 1. 删除旧向量
            List<DocumentChunk> chunks = documentChunkMapper.selectByDocumentId(docId);
            List<String> vectorDocIds = new ArrayList<>();
            for (DocumentChunk chunk : chunks) {
                if (chunk.getVectorDocId() != null && !chunk.getVectorDocId().isBlank()) {
                    vectorDocIds.add(chunk.getVectorDocId());
                }
            }
            documentVectorService.deleteDocVectors(vectorDocIds);
            // 2. 删除旧切块（重建后章节路径/元数据等全部重新生成）
            documentChunkMapper.deleteByDocumentId(docId);
            documentMapper.updateChunkCount(doc.getPdfId(), 0);
            evictStatusCache(doc.getPdfId());
            // 3. 触发异步重新解析
            documentVectorService.prepareChunksAsync(userId, doc.getKnowledgeBaseId(), docId, doc.getPdfId(), file);
        } finally {
            redisLockUtil.unlock(lockKey);
        }
    }

    @Override
    public void delete(Long userId, Long docId) {
        Document doc = requireOwned(userId, docId);
        String lockKey = RedisKeyConstants.DOC_INDEX_LOCK_PREFIX + doc.getPdfId();
        if (!redisLockUtil.tryLock(lockKey)) {
            throw new RuntimeException("文献正在写入向量库，请稍后重试");
        }
        try {
            invalidateDocCache(doc);
            deleteInternal(doc);
        } finally {
            redisLockUtil.unlock(lockKey);
        }
    }

    private void deleteInternal(Document doc) {
        Long docId = doc.getId();
        // 1. 删除向量
        List<DocumentChunk> chunks = documentChunkMapper.selectByDocumentId(docId);
        List<String> vectorDocIds = new ArrayList<>();
        for (DocumentChunk chunk : chunks) {
            if (chunk.getVectorDocId() != null && !chunk.getVectorDocId().isBlank()) {
                vectorDocIds.add(chunk.getVectorDocId());
            }
        }
        documentVectorService.deleteDocVectors(vectorDocIds);
        // 2. 删除磁盘文件（PDF + Markdown 产物）
        if (doc.getStoragePath() != null && !doc.getStoragePath().isBlank()) {
            fileStorageService.delete(Path.of(doc.getStoragePath()));
        }
        if (doc.getMdPath() != null && !doc.getMdPath().isBlank()) {
            fileStorageService.delete(Path.of(doc.getMdPath()));
        }
        // 3. 删除关联会话/消息/引用
        deleteConversationsByDocument(docId);
        // 4. 删除数据库行
        documentChunkMapper.deleteByDocumentId(docId);
        documentMapper.deleteById(docId);
        // 5. 清理状态缓存（锁由 RLock 释放，无需手动删 key）
        evictStatusCache(doc.getPdfId());
    }

    @Override
    public Resource getFile(Long userId, Long docId) {
        Document doc = requireOwned(userId, docId);
        return fileStorageService.load(Path.of(doc.getStoragePath()));
    }

    @Override
    public DocumentStatusVO getStatus(Long userId, Long docId) {
        Document doc = requireOwned(userId, docId);
        String cacheKey = RedisKeyConstants.DOC_STATUS_KEY_PREFIX + doc.getPdfId();
        String json = redisLockUtil.readCache(cacheKey);
        if (json != null) {
            try {
                return objectMapper.readValue(json, DocumentStatusVO.class);
            } catch (Exception e) {
                redisLockUtil.deleteCache(cacheKey);
            }
        }
        DocumentStatusVO vo = new DocumentStatusVO()
                .setPdfId(doc.getPdfId())
                .setStatus(doc.getStatus())
                .setChunkCount(doc.getChunkCount())
                .setErrorMessage(doc.getErrorMessage())
                .setIndexedTime(doc.getIndexedTime());
        // 只缓存终态（READY/FAILED），瞬时态不缓存，避免与状态迁移竞争产生陈旧缓存
        if (DocumentStatus.READY.equals(doc.getStatus()) || DocumentStatus.FAILED.equals(doc.getStatus())) {
            redisLockUtil.writeCache(cacheKey, objectMapper, vo);
        }
        return vo;
    }

    @Override
    public void index(Long userId, Long docId) {
        Document doc = requireOwned(userId, docId);
        String lockKey = RedisKeyConstants.DOC_INDEX_LOCK_PREFIX + doc.getPdfId();
        if (!redisLockUtil.tryLock(lockKey)) {
            throw new RuntimeException("文献正在写入向量库，请勿重复提交");
        }
        try {
            if (!DocumentStatus.REVIEW_REQUIRED.equals(doc.getStatus())) {
                throw new RuntimeException("当前状态不允许写入向量库, 状态:" + doc.getStatus());
            }
            invalidateDocCache(doc);
            documentVectorService.indexReviewedChunks(userId, doc.getKnowledgeBaseId(), docId, doc.getPdfId());
        } finally {
            redisLockUtil.unlock(lockKey);
        }
    }

    @Override
    public void reindex(Long userId, Long docId) {
        Document doc = requireOwned(userId, docId);
        // 与首次索引共用同一把锁，保证 index/reindex/delete/reparse 互斥
        String lockKey = RedisKeyConstants.DOC_INDEX_LOCK_PREFIX + doc.getPdfId();
        if (!redisLockUtil.tryLock(lockKey)) {
            throw new RuntimeException("文献正在重新写入向量库，请勿重复提交");
        }
        try {
            invalidateDocCache(doc);
            documentVectorService.reindexChunks(userId, doc.getKnowledgeBaseId(), docId, doc.getPdfId());
        } finally {
            redisLockUtil.unlock(lockKey);
        }
    }

    @Override
    public List<ChunkVO> listChunks(Long userId, Long docId) {
        requireOwned(userId, docId);
        List<ChunkVO> vos = new ArrayList<>();
        for (DocumentChunk chunk : documentChunkMapper.selectByDocumentId(docId)) {
            ChunkVO vo = new ChunkVO();
            BeanUtils.copyProperties(chunk, vo);
            vo.setMetadata(JsonUtils.readMap(chunk.getMetadataJson()));
            vos.add(vo);
        }
        return vos;
    }

    @Override
    public String getContent(Long userId, Long docId) {
        Document doc = requireOwned(userId, docId);
        // 优先返回同目录的 .md 文件（真实解析产物）
        if (doc.getMdPath() != null && !doc.getMdPath().isBlank()) {
            try {
                Path md = Path.of(doc.getMdPath());
                if (Files.exists(md)) {
                    return Files.readString(md, java.nio.charset.StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                log.warn("读取Markdown文件失败 docId={}, path={}", docId, doc.getMdPath(), e);
            }
        }
        // 回退：从切块拼接（旧文档没有 md 文件）
        StringBuilder sb = new StringBuilder();
        int lastPage = -1;
        for (DocumentChunk chunk : documentChunkMapper.selectByDocumentId(docId)) {
            Integer page = chunk.getPageNumber();
            if (page != null && !page.equals(lastPage)) {
                sb.append("\n\n<!--PAGE_SEPARATOR-->\n\n");
                lastPage = page;
            }
            if (chunk.getContent() != null) {
                sb.append(chunk.getContent()).append("\n\n");
            }
        }
        return sb.toString();
    }

    @Override
    public long countDocuments(Long kbId) {
        return documentMapper.countByKbId(kbId);
    }

    @Override
    public List<Long> listDocumentIds(Long kbId) {
        return documentMapper.selectIdsByKbId(kbId);
    }

    @Override
    public List<Document> listByPdfIds(List<String> pdfIds) {
        if (pdfIds == null || pdfIds.isEmpty()) {
            return List.of();
        }
        return documentMapper.selectByPdfIds(pdfIds);
    }

    @Override
    public Document requireOwned(Long userId, Long docId) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null || !doc.getUserId().equals(userId)) {
            throw new RuntimeException("文献不存在");
        }
        return doc;
    }

    private void deleteConversationsByDocument(Long docId) {
        List<Long> convIds = conversationMapper.selectByDocumentId(docId).stream()
                .map(c -> c.getId()).toList();
        deleteConversationRows(convIds);
    }

    @Override
    public void deleteKbConversations(Long kbId) {
        List<Long> convIds = conversationMapper.selectByKbId(kbId).stream()
                .map(c -> c.getId()).toList();
        deleteConversationRows(convIds);
    }

    private void deleteConversationRows(List<Long> convIds) {
        if (convIds.isEmpty()) {
            return;
        }
        List<Long> messageIds = messageMapper.selectIdsByConversationIds(convIds);
        if (!messageIds.isEmpty()) {
            messageCitationMapper.deleteByMessageIds(messageIds);
        }
        messageMapper.deleteByConversationIds(convIds);
        conversationMapper.deleteByIds(convIds);
    }

    private void evictStatusCache(String pdfId) {
        if (pdfId == null || pdfId.isBlank()) {
            return;
        }
        redisLockUtil.deleteCache(RedisKeyConstants.DOC_STATUS_KEY_PREFIX + pdfId);
    }

    /** 文献内容变更（写入/重建/删除/重解析）时失效该文献范围的语义缓存 */
    private void invalidateDocCache(Document doc) {
        String filter = "user_id == '" + doc.getUserId() + "' && document_id == '" + doc.getPdfId() + "'";
        ragCacheService.invalidate(doc.getUserId(), new RagRetrievalService.RagScope(true,
                doc.getKnowledgeBaseId(), doc.getId(), doc.getPdfId(), filter));
    }

    private DocumentVO toVO(Document doc) {
        DocumentVO vo = new DocumentVO();
        BeanUtils.copyProperties(doc, vo);
        vo.setAuthors(JsonUtils.readStringList(doc.getAuthors()));
        vo.setKeywords(JsonUtils.readStringList(doc.getKeywords()));
        vo.setTags(doc.getTags() == null || doc.getTags().isBlank()
                ? List.of() : List.of(doc.getTags().split(",")));
        return vo;
    }

    private String stripExtension(String filename) {
        if (filename == null) {
            return null;
        }
        int idx = filename.lastIndexOf('.');
        return idx > 0 ? filename.substring(0, idx) : filename;
    }
}
