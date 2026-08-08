package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.RefreshToken;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RefreshTokenMapper {

    int insert(@Param("token") RefreshToken token);

    RefreshToken selectByTokenHash(@Param("tokenHash") String tokenHash);

    /** 标记已轮换：revoked=1 并记录新 jti */
    int markRotated(@Param("id") Long id, @Param("replacedBy") String replacedBy);

    /** 吊销单个 refresh token */
    int revokeById(@Param("id") Long id);

    /** 吊销用户全部未吊销的 refresh token（疑似被盗用时） */
    int revokeAllByUserId(@Param("userId") Long userId);
}
