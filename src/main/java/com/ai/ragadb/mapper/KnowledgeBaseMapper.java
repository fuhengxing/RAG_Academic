package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.KnowledgeBase;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface KnowledgeBaseMapper {

    int insert(@Param("kb") KnowledgeBase kb);

    KnowledgeBase selectById(@Param("id") Long id);

    List<KnowledgeBase> selectByUserId(@Param("userId") Long userId);

    int update(@Param("kb") KnowledgeBase kb);

    int deleteById(@Param("id") Long id);
}
