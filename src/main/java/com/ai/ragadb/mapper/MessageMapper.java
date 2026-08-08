package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.Message;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface MessageMapper {

    int insert(@Param("msg") Message msg);

    List<Message> selectByConversationId(@Param("conversationId") Long conversationId);

    /** 最近N条消息（上下文用），按时间倒序取再正序返回 */
    List<Message> selectRecentByConversationId(@Param("conversationId") Long conversationId,
                                               @Param("limit") int limit);

    /** 级联删除用 */
    List<Long> selectIdsByConversationIds(@Param("conversationIds") List<Long> conversationIds);

    int deleteByConversationIds(@Param("conversationIds") List<Long> conversationIds);

    int deleteById(@Param("id") Long id);
}
