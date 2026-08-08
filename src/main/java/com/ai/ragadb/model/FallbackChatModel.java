package com.ai.ragadb.model;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

@Slf4j
public class FallbackChatModel implements ChatModel {

    private final ChatModel primary;
    private final ChatModel fallback;

    public FallbackChatModel(ChatModel primary, ChatModel fallback) {
        this.primary = primary;
        this.fallback = fallback;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        try {
            return primary.call(prompt);
        } catch (Exception e) {
            log.warn("主模型调用失败，降级到本地模型: {}", e.getMessage());
            return fallback.call(prompt);
        }
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        try {
            return primary.stream(prompt)
                    .onErrorResume(e -> {
                        log.warn("主模型流式调用失败，降级到本地模型: {}", e.getMessage());
                        return fallback.stream(prompt);
                    });
        } catch (Exception e) {
            log.warn("主模型流式调用失败（同步异常），降级到本地模型: {}", e.getMessage());
            return fallback.stream(prompt);
        }
    }
}
