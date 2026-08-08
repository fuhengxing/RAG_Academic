package com.ai.ragadb.service.impl;

import com.ai.ragadb.domain.po.Message;
import com.ai.ragadb.domain.po.MessageCitation;
import com.ai.ragadb.domain.vo.CitationVO;
import com.ai.ragadb.domain.vo.MessageVO;
import com.ai.ragadb.mapper.MessageCitationMapper;
import com.ai.ragadb.mapper.MessageMapper;
import com.ai.ragadb.service.MessageService;
import com.ai.ragadb.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MessageServiceImpl implements MessageService {

    private final MessageMapper messageMapper;
    private final MessageCitationMapper messageCitationMapper;

    @Override
    public Message save(Long userId, Long conversationId, String role, String content, String sourcesJson) {
        Message msg = new Message()
                .setUserId(userId)
                .setConversationId(conversationId)
                .setRole(role)
                .setContent(content)
                .setSourcesJson(sourcesJson);
        messageMapper.insert(msg);
        return msg;
    }

    @Override
    public List<MessageVO> listByConversation(Long userId, Long conversationId) {
        List<Message> messages = messageMapper.selectByConversationId(conversationId);
        if (messages.isEmpty()) {
            return List.of();
        }
        List<Long> messageIds = messages.stream().map(Message::getId).toList();
        List<MessageCitation> citations = messageCitationMapper.selectByMessageIds(messageIds);

        List<MessageVO> vos = new ArrayList<>();
        for (Message msg : messages) {
            MessageVO vo = new MessageVO()
                    .setId(msg.getId())
                    .setRole(msg.getRole())
                    .setContent(msg.getContent())
                    .setCreatedTime(msg.getCreatedTime());
            // 优先使用落库的引用行；sources_json 作为快照兜底
            List<CitationVO> sources = toCitationVOs(citations, msg.getId());
            if (sources == null || sources.isEmpty()) {
                sources = JsonUtils.readCitationList(msg.getSourcesJson());
            }
            vo.setSources(sources == null ? List.of() : sources);
            vos.add(vo);
        }
        return vos;
    }

    @Override
    public List<Message> loadRecent(Long conversationId, int limit) {
        List<Message> recent = messageMapper.selectRecentByConversationId(conversationId, limit);
        java.util.Collections.reverse(recent);
        return recent;
    }

    @Override
    public void saveCitations(Long userId, Long messageId, List<CitationVO> sources) {
        if (sources == null || sources.isEmpty()) {
            return;
        }
        List<MessageCitation> rows = new ArrayList<>();
        for (CitationVO source : sources) {
            rows.add(new MessageCitation()
                    .setUserId(userId)
                    .setMessageId(messageId)
                    .setDocumentId(source.getDocumentId())
                    .setChunkId(source.getChunkId())
                    .setCitationIndex(source.getIndex())
                    .setDocumentName(source.getDocumentName())
                    .setPageNumber(source.getPageNumber())
                    .setSectionPath(source.getSectionPath())
                    .setSnippet(source.getSnippet()));
        }
        messageCitationMapper.batchInsert(rows);
    }

    private List<CitationVO> toCitationVOs(List<MessageCitation> citations, Long messageId) {
        List<CitationVO> vos = new ArrayList<>();
        for (MessageCitation cit : citations) {
            if (cit.getMessageId().equals(messageId)) {
                vos.add(new CitationVO()
                        .setIndex(cit.getCitationIndex())
                        .setDocumentId(cit.getDocumentId())
                        .setChunkId(cit.getChunkId())
                        .setDocumentName(cit.getDocumentName())
                        .setPageNumber(cit.getPageNumber())
                        .setSectionPath(cit.getSectionPath())
                        .setSnippet(cit.getSnippet()));
            }
        }
        return vos.isEmpty() ? null : vos;
    }
}
