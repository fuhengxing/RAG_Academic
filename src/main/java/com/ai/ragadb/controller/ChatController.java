package com.ai.ragadb.controller;

import com.ai.ragadb.domain.dto.ChatStreamRequestDTO;
import com.ai.ragadb.security.SecurityUtils;
import com.ai.ragadb.service.ChatStreamService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final ChatStreamService chatStreamService;

    /**
     * 流式问答（SSE）：
     * event: sources → event: delta* → event: done（或 event: error）
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@Valid @RequestBody ChatStreamRequestDTO dto,
                                                HttpServletResponse response) {
        // 流式响应显式关闭连接，避免经代理转发时连接悬挂
        response.setHeader("Connection", "close");
        return chatStreamService.stream(SecurityUtils.requireCurrentUserId(), dto);
    }
}
