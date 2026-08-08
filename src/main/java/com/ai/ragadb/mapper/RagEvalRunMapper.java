package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.RagEvalRun;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RagEvalRunMapper {

    int insert(@Param("run") RagEvalRun run);
}
