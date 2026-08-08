package com.ai.ragadb.service;

import com.ai.ragadb.domain.dto.ChatStreamRequestDTO;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

public interface ChatStreamService {

    /**
     * 流式问答（SSE）：
     * event: sources（引用来源列表）→ event: delta（增量文本）→ event: done
     */
    Flux<ServerSentEvent<String>> stream(Long userId, ChatStreamRequestDTO dto);
}
