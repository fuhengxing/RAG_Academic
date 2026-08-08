package com.ai.ragadb.service.impl;

import com.ai.ragadb.domain.dto.LoginDTO;
import com.ai.ragadb.domain.dto.RefreshTokenDTO;
import com.ai.ragadb.domain.dto.RegisterDTO;
import com.ai.ragadb.domain.po.AppUser;
import com.ai.ragadb.domain.po.KnowledgeBase;
import com.ai.ragadb.domain.po.RefreshToken;
import com.ai.ragadb.domain.vo.LoginVO;
import com.ai.ragadb.domain.vo.UserVO;
import com.ai.ragadb.mapper.AppUserMapper;
import com.ai.ragadb.mapper.KnowledgeBaseMapper;
import com.ai.ragadb.mapper.RefreshTokenMapper;
import com.ai.ragadb.security.JwtService;
import com.ai.ragadb.service.AuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final AppUserMapper appUserMapper;
    private final RefreshTokenMapper refreshTokenMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Override
    public UserVO register(RegisterDTO dto) {
        if (appUserMapper.selectByUsername(dto.getUsername()) != null) {
            throw new RuntimeException("用户名已存在");
        }
        AppUser user = new AppUser()
                .setUsername(dto.getUsername())
                .setPassword(passwordEncoder.encode(dto.getPassword()))
                .setNickname(dto.getNickname());
        appUserMapper.insert(user);

        // 注册即建默认知识库
        knowledgeBaseMapper.insert(new KnowledgeBase()
                .setUserId(user.getId())
                .setName("我的文献库")
                .setDescription("默认文献知识库"));
        log.info("用户注册成功: id={}, username={}", user.getId(), user.getUsername());
        return toUserVO(user);
    }

    @Override
    public LoginVO login(LoginDTO dto) {
        AppUser user = appUserMapper.selectByUsername(dto.getUsername());
        if (user == null || !passwordEncoder.matches(dto.getPassword(), user.getPassword())) {
            throw new RuntimeException("用户名或密码错误");
        }
        return issueTokenPair(user);
    }

    @Override
    public LoginVO refresh(RefreshTokenDTO dto) {
        try {
            // 校验签名与有效期
            jwtService.parseToken(dto.getRefreshToken());
        } catch (Exception e) {
            throw new RuntimeException("登录已过期，请重新登录");
        }
        RefreshToken row = refreshTokenMapper.selectByTokenHash(jwtService.hashToken(dto.getRefreshToken()));
        if (row == null) {
            throw new RuntimeException("登录已过期，请重新登录");
        }
        if (Boolean.TRUE.equals(row.getRevoked())) {
            // 已轮换/吊销的 token 被再次使用，疑似被盗用：吊销该用户全部会话
            refreshTokenMapper.revokeAllByUserId(row.getUserId());
            throw new RuntimeException("登录已过期，请重新登录");
        }
        if (row.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new RuntimeException("登录已过期，请重新登录");
        }
        AppUser user = appUserMapper.selectById(row.getUserId());
        if (user == null) {
            throw new RuntimeException("用户不存在");
        }
        // 轮换：吊销旧 token，签发新 token
        String newAccess = jwtService.generateAccessToken(user.getId(), user.getUsername());
        String newRefresh = jwtService.generateRefreshToken(user.getId());
        String newJti = jwtService.parseToken(newRefresh).getId();
        refreshTokenMapper.markRotated(row.getId(), newJti);
        refreshTokenMapper.insert(new RefreshToken()
                .setUserId(user.getId())
                .setTokenId(newJti)
                .setTokenHash(jwtService.hashToken(newRefresh))
                .setExpiresAt(LocalDateTime.now().plus(jwtService.getRefreshTtl())));
        return buildLoginVO(user, newAccess, newRefresh);
    }

    @Override
    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            RefreshToken row = refreshTokenMapper.selectByTokenHash(jwtService.hashToken(refreshToken));
            if (row != null) {
                refreshTokenMapper.revokeById(row.getId());
            }
        }
    }

    private LoginVO issueTokenPair(AppUser user) {
        String access = jwtService.generateAccessToken(user.getId(), user.getUsername());
        String refresh = jwtService.generateRefreshToken(user.getId());
        String jti = jwtService.parseToken(refresh).getId();
        refreshTokenMapper.insert(new RefreshToken()
                .setUserId(user.getId())
                .setTokenId(jti)
                .setTokenHash(jwtService.hashToken(refresh))
                .setExpiresAt(LocalDateTime.now().plus(jwtService.getRefreshTtl())));
        return buildLoginVO(user, access, refresh);
    }

    private LoginVO buildLoginVO(AppUser user, String access, String refresh) {
        return new LoginVO()
                .setAccessToken(access)
                .setRefreshToken(refresh)
                .setExpiresInSeconds((int) jwtService.getAccessTtl().toSeconds())
                .setUser(toUserVO(user));
    }

    private UserVO toUserVO(AppUser user) {
        return new UserVO()
                .setId(user.getId())
                .setUsername(user.getUsername())
                .setNickname(user.getNickname())
                .setEmail(user.getEmail())
                .setAvatar(user.getAvatar())
                .setCreatedTime(user.getCreatedTime());
    }
}
