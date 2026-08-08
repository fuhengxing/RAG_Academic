package com.ai.ragadb.controller;

import com.ai.ragadb.domain.dto.LoginDTO;
import com.ai.ragadb.domain.dto.RefreshTokenDTO;
import com.ai.ragadb.domain.dto.RegisterDTO;
import com.ai.ragadb.domain.vo.LoginVO;
import com.ai.ragadb.domain.vo.Result;
import com.ai.ragadb.domain.vo.UserVO;
import com.ai.ragadb.security.JwtService;
import com.ai.ragadb.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final JwtService jwtService;

    @PostMapping("/register")
    public Result register(@Valid @RequestBody RegisterDTO dto) {
        UserVO userVO = authService.register(dto);
        return Result.ok(userVO);
    }

    @PostMapping("/login")
    public Result login(@Valid @RequestBody LoginDTO dto) {
        return Result.ok(authService.login(dto));
    }

    @PostMapping("/refresh")
    public Result refresh(@Valid @RequestBody RefreshTokenDTO dto) {
        return Result.ok(authService.refresh(dto));
    }

    @PostMapping("/logout")
    public Result logout(@RequestHeader(value = "Authorization", required = false) String authorization,
                         @RequestBody(required = false) RefreshTokenDTO dto) {
        // 1. access token 加入黑名单，立即失效
        if (authorization != null && authorization.startsWith("Bearer ")) {
            try {
                jwtService.blacklistAccessToken(authorization.substring(7));
            } catch (Exception ignored) {
                // token 已失效则无需拉黑
            }
        }
        // 2. 吊销 refresh token
        authService.logout(dto != null ? dto.getRefreshToken() : null);
        return Result.ok();
    }
}
