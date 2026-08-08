package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.RagRetrievalLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RagRetrievalLogMapper {

    int insert(@Param("log") RagRetrievalLog log);
}
