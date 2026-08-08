package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.MessageCitation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface MessageCitationMapper {

    int batchInsert(@Param("citations") List<MessageCitation> citations);

    List<MessageCitation> selectByMessageIds(@Param("messageIds") List<Long> messageIds);

    int deleteByMessageIds(@Param("messageIds") List<Long> messageIds);
}
