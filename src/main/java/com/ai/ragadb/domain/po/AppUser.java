package com.ai.ragadb.domain.po;

import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
public class AppUser {

    private Long id;

    /** 登录名 */
    private String username;

    /** BCrypt 哈希 */
    private String password;

    /** 昵称 */
    private String nickname;

    /** 邮箱 */
    private String email;

    /** 头像URL */
    private String avatar;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
