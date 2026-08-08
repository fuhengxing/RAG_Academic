package com.ai.ragadb.domain.vo;

import lombok.Data;
import lombok.experimental.Accessors;

@Data
@Accessors(chain = true)
public class LoginVO {

    private String accessToken;

    private String refreshToken;

    /** access token 有效期（秒） */
    private Integer expiresInSeconds;

    private UserVO user;
}
