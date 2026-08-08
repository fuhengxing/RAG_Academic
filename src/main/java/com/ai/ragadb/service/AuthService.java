package com.ai.ragadb.service;

import com.ai.ragadb.domain.dto.LoginDTO;
import com.ai.ragadb.domain.dto.RefreshTokenDTO;
import com.ai.ragadb.domain.dto.RegisterDTO;
import com.ai.ragadb.domain.vo.LoginVO;
import com.ai.ragadb.domain.vo.UserVO;

public interface AuthService {

    UserVO register(RegisterDTO dto);

    LoginVO login(LoginDTO dto);

    LoginVO refresh(RefreshTokenDTO dto);

    void logout(String refreshToken);
}
