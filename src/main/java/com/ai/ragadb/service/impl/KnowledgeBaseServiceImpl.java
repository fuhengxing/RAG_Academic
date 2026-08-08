package com.ai.ragadb.service.impl;

import com.ai.ragadb.constants.RedisKeyConstants;
import com.ai.ragadb.domain.dto.KnowledgeBaseCreateDTO;
import com.ai.ragadb.domain.dto.KnowledgeBaseUpdateDTO;
import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.po.KnowledgeBase;
import com.ai.ragadb.domain.vo.KnowledgeBaseVO;
import com.ai.ragadb.mapper.KnowledgeBaseMapper;
import com.ai.ragadb.rag.service.RagCacheService;
import com.ai.ragadb.rag.service.RagRetrievalService;
import com.ai.ragadb.service.DocumentService;
import com.ai.ragadb.service.KnowledgeBaseService;
import com.ai.ragadb.utils.RedisLockUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DocumentService documentService;
    private final RedisLockUtil redisLockUtil;
    private final RagCacheService ragCacheService;

    @Override
    public List<KnowledgeBaseVO> list(Long userId) {
        List<KnowledgeBaseVO> vos = new ArrayList<>();
        for (KnowledgeBase kb : knowledgeBaseMapper.selectByUserId(userId)) {
            vos.add(toVO(kb, documentService.countDocuments(kb.getId())));
        }
        return vos;
    }

    @Override
    public KnowledgeBaseVO create(Long userId, KnowledgeBaseCreateDTO dto) {
        KnowledgeBase kb = new KnowledgeBase()
                .setUserId(userId)
                .setName(dto.getName())
                .setDescription(dto.getDescription());
        knowledgeBaseMapper.insert(kb);
        return toVO(kb, 0);
    }

    @Override
    public KnowledgeBaseVO get(Long userId, Long kbId) {
        KnowledgeBase kb = requireOwned(userId, kbId);
        return toVO(kb, documentService.countDocuments(kbId));
    }

    @Override
    public void update(Long userId, Long kbId, KnowledgeBaseUpdateDTO dto) {
        KnowledgeBase kb = requireOwned(userId, kbId);
        if (dto.getName() != null && !dto.getName().isBlank()) {
            kb.setName(dto.getName());
        }
        if (dto.getDescription() != null) {
            kb.setDescription(dto.getDescription());
        }
        knowledgeBaseMapper.update(kb);
    }

    @Override
    public void delete(Long userId, Long kbId) {
        String lockKey = RedisKeyConstants.KB_DELETE_LOCK_PREFIX + kbId;
        if (!redisLockUtil.tryLock(lockKey)) {
            throw new RuntimeException("知识库正在删除中，请勿重复操作");
        }
        // 预取所有文献的索引锁（按 docId 升序，保证锁顺序一致避免死锁），
        // 防止删除过程中有文献正在写入向量库（删除中途失败会留下部分删除，先锁定再删）
        List<Long> docIds = new ArrayList<>(documentService.listDocumentIds(kbId));
        docIds.sort(Long::compareTo);
        List<String> heldDocLocks = new ArrayList<>();
        try {
            KnowledgeBase kb = requireOwned(userId, kbId);
            for (Long docId : docIds) {
                Document doc = documentService.requireOwned(userId, docId);
                String docLockKey = RedisKeyConstants.DOC_INDEX_LOCK_PREFIX + doc.getPdfId();
                if (!redisLockUtil.tryLock(docLockKey)) {
                    throw new RuntimeException("文献正在写入向量库，请稍后重试");
                }
                heldDocLocks.add(docLockKey);
            }
            // 逐篇删除文献（每篇内部：向量 → 磁盘 → MySQL 行；文档锁可重入）
            for (Long docId : docIds) {
                documentService.delete(userId, docId);
            }
            // 删除知识库范围的会话（含消息/引用）
            documentService.deleteKbConversations(kbId);
            // 失效知识库范围的语义缓存（单文献缓存已由逐篇 delete 失效）
            String filter = "user_id == '" + userId + "' && knowledge_base_id == '" + kbId + "'";
            ragCacheService.invalidate(userId, new RagRetrievalService.RagScope(false, kbId, null, null, filter));
            knowledgeBaseMapper.deleteById(kbId);
        } finally {
            for (String held : heldDocLocks) {
                redisLockUtil.unlock(held);
            }
            redisLockUtil.unlock(lockKey);
        }
    }

    private KnowledgeBase requireOwned(Long userId, Long kbId) {
        KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null || !kb.getUserId().equals(userId)) {
            throw new RuntimeException("知识库不存在");
        }
        return kb;
    }

    private KnowledgeBaseVO toVO(KnowledgeBase kb, long documentCount) {
        return new KnowledgeBaseVO()
                .setId(kb.getId())
                .setName(kb.getName())
                .setDescription(kb.getDescription())
                .setDocumentCount((int) documentCount)
                .setCreatedTime(kb.getCreatedTime())
                .setUpdatedTime(kb.getUpdatedTime());
    }
}
