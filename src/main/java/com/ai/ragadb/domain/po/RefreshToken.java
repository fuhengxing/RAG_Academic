package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class RefreshToken {

    private Long id;

    private Long userId;

    /** JWT jti */
    private String tokenId;

    /** SHA-256(refreshToken) */
    private String tokenHash;

    private LocalDateTime expiresAt;

    /** 是否已吊销 */
    private Boolean revoked;

    /** 轮换后的新 jti */
    private String replacedBy;

    private LocalDateTime createdTime;
}
