package com.ai.ragadb.service;

import com.ai.ragadb.domain.dto.ConversationCreateDTO;
import com.ai.ragadb.domain.po.Conversation;
import com.ai.ragadb.domain.vo.ConversationVO;
import com.ai.ragadb.domain.vo.MessageVO;

import java.util.List;

public interface ConversationService {

    List<ConversationVO> list(Long userId, Long kbId, Long documentId);

    ConversationVO create(Long userId, ConversationCreateDTO dto);

    void rename(Long userId, Long convId, String title);

    /** 级联删除会话及其消息、引用 */
    void delete(Long userId, Long convId);

    List<MessageVO> messages(Long userId, Long convId);

    Conversation requireOwned(Long userId, Long convId);
}
