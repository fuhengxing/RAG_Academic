package com.ai.ragadb.config;

import com.ai.ragadb.model.FallbackChatModel;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration
public class FallbackModelConfiguration {

    @Value("${spring.ai.openai.chat.base-url}")
    private String primaryBaseUrl;

    @Value("${spring.ai.openai.chat.api-key:}")
    private String primaryApiKey;

    @Value("${spring.ai.openai.chat.options.model}")
    private String primaryModel;

    @Value("${app.model.fallback.base-url:http://localhost:11434}")
    private String fallbackBaseUrl;

    @Value("${app.model.fallback.model:qwen2.5-instruct:latest}")
    private String fallbackModel;

    @Bean("deepseekChatModel")
    OpenAiChatModel deepseekChatModel() {
        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(primaryBaseUrl)
                .apiKey(primaryApiKey)
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model(primaryModel).build())
                .build();
    }

    @Bean("ollamaChatModel")
    OpenAiChatModel ollamaChatModel() {
        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(fallbackBaseUrl)
                .apiKey("ollama")
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model(fallbackModel).build())
                .build();
    }

    @Bean
    @Primary
    FallbackChatModel fallbackChatModel(
            @Qualifier("deepseekChatModel") ChatModel primary,
            @Qualifier("ollamaChatModel") ChatModel fallback) {
        return new FallbackChatModel(primary, fallback);
    }
}
