package com.ai.ragadb.config;

import com.ai.ragadb.prompts.RagPrompts;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CommonConfiguration {

    /**
     * RAG 问答客户端：系统提示词强制 [n] 引用编号，检索由 ChatStreamService 手动完成
     */
    @Bean
    public ChatClient ragChatClient(ChatModel model) {
        return ChatClient.builder(model)
                .defaultSystem(RagPrompts.RAG_SYSTEM)
                .defaultAdvisors(SimpleLoggerAdvisor.builder().build())
                .build();
    }

    /**
     * 元数据抽取客户端：无记忆、无 advisor，单次调用
     */
    @Bean
    public ChatClient metadataChatClient(ChatModel model) {
        return ChatClient.builder(model)
                .defaultSystem(RagPrompts.METADATA_EXTRACT)
                .build();
    }
}
