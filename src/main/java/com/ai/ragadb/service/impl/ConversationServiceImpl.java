package com.ai.ragadb.service.impl;

import com.ai.ragadb.domain.dto.ConversationCreateDTO;
import com.ai.ragadb.domain.po.Conversation;
import com.ai.ragadb.domain.po.Message;
import com.ai.ragadb.domain.vo.ConversationVO;
import com.ai.ragadb.domain.vo.MessageVO;
import com.ai.ragadb.mapper.ConversationMapper;
import com.ai.ragadb.mapper.MessageCitationMapper;
import com.ai.ragadb.mapper.MessageMapper;
import com.ai.ragadb.service.ConversationService;
import com.ai.ragadb.service.MessageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ConversationServiceImpl implements ConversationService {

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final MessageCitationMapper messageCitationMapper;
    private final MessageService messageService;

    @Override
    public List<ConversationVO> list(Long userId, Long kbId, Long documentId) {
        List<Conversation> conversations;
        if (documentId != null) {
            conversations = conversationMapper.selectByUserAndDocument(userId, documentId);
        } else if (kbId != null) {
            conversations = conversationMapper.selectByUserAndKb(userId, kbId);
        } else {
            throw new RuntimeException("请指定知识库或文献范围");
        }
        List<ConversationVO> vos = new ArrayList<>();
        for (Conversation conv : conversations) {
            vos.add(toVO(conv));
        }
        return vos;
    }

    @Override
    public ConversationVO create(Long userId, ConversationCreateDTO dto) {
        if (dto.getKnowledgeBaseId() == null && dto.getDocumentId() == null) {
            throw new RuntimeException("请指定知识库或文献范围");
        }
        if (dto.getKnowledgeBaseId() != null && dto.getDocumentId() != null) {
            throw new RuntimeException("知识库范围与文献范围不能同时指定");
        }
        Conversation conv = new Conversation()
                .setUserId(userId)
                .setKnowledgeBaseId(dto.getKnowledgeBaseId())
                .setDocumentId(dto.getDocumentId())
                .setTitle(dto.getTitle());
        conversationMapper.insert(conv);
        return toVO(conv);
    }

    @Override
    public void rename(Long userId, Long convId, String title) {
        requireOwned(userId, convId);
        conversationMapper.updateTitle(convId, title);
    }

    @Override
    public void delete(Long userId, Long convId) {
        requireOwned(userId, convId);
        List<Long> convIds = List.of(convId);
        List<Long> messageIds = messageMapper.selectIdsByConversationIds(convIds);
        if (!messageIds.isEmpty()) {
            messageCitationMapper.deleteByMessageIds(messageIds);
        }
        messageMapper.deleteByConversationIds(convIds);
        conversationMapper.deleteById(convId);
    }

    @Override
    public List<MessageVO> messages(Long userId, Long convId) {
        requireOwned(userId, convId);
        return messageService.listByConversation(userId, convId);
    }

    @Override
    public Conversation requireOwned(Long userId, Long convId) {
        Conversation conv = conversationMapper.selectById(convId);
        if (conv == null || !conv.getUserId().equals(userId)) {
            throw new RuntimeException("会话不存在");
        }
        return conv;
    }

    private ConversationVO toVO(Conversation conv) {
        return new ConversationVO()
                .setId(conv.getId())
                .setKnowledgeBaseId(conv.getKnowledgeBaseId())
                .setDocumentId(conv.getDocumentId())
                .setTitle(conv.getTitle())
                .setCreatedTime(conv.getCreatedTime())
                .setUpdatedTime(conv.getUpdatedTime());
    }
}
