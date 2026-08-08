package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.AppUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AppUserMapper {

    int insert(@Param("user") AppUser user);

    AppUser selectById(@Param("id") Long id);

    AppUser selectByUsername(@Param("username") String username);
}
