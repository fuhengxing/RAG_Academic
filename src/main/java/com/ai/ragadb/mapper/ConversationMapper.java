package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.Conversation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface ConversationMapper {

    int insert(@Param("conv") Conversation conv);

    Conversation selectById(@Param("id") Long id);

    /** 单文档范围内的会话 */
    List<Conversation> selectByUserAndDocument(@Param("userId") Long userId,
                                               @Param("documentId") Long documentId);

    /** 知识库范围内的会话 */
    List<Conversation> selectByUserAndKb(@Param("userId") Long userId,
                                         @Param("knowledgeBaseId") Long knowledgeBaseId);

    /** 级联删除用：查询文档下的会话 */
    List<Conversation> selectByDocumentId(@Param("documentId") Long documentId);

    /** 级联删除用：查询知识库下的会话 */
    List<Conversation> selectByKbId(@Param("knowledgeBaseId") Long knowledgeBaseId);

    int updateTitle(@Param("id") Long id, @Param("title") String title);

    int deleteById(@Param("id") Long id);

    int deleteByIds(@Param("ids") List<Long> ids);

    int deleteByDocumentId(@Param("documentId") Long documentId);

    int deleteByKbId(@Param("knowledgeBaseId") Long knowledgeBaseId);
}
