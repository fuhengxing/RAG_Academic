package com.ai.ragadb.service;

import com.ai.ragadb.domain.po.Message;
import com.ai.ragadb.domain.vo.CitationVO;
import com.ai.ragadb.domain.vo.MessageVO;

import java.util.List;

public interface MessageService {

    Message save(Long userId, Long conversationId, String role, String content, String sourcesJson);

    List<MessageVO> listByConversation(Long userId, Long conversationId);

    /** 最近N条消息（时间正序，用于问答上下文） */
    List<Message> loadRecent(Long conversationId, int limit);

    /** 保存助手消息的引用来源（message_citation 行） */
    void saveCitations(Long userId, Long messageId, List<CitationVO> sources);
}
