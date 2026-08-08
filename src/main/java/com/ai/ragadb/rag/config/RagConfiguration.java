package com.ai.ragadb.rag.config;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chroma.vectorstore.ChromaApi;
import org.springframework.ai.chroma.vectorstore.ChromaVectorStore;
import org.springframework.ai.chroma.vectorstore.common.ChromaApiConstants;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.BatchingStrategy;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.TokenCountBatchingStrategy;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreProperties;
import org.springframework.ai.vectorstore.observation.VectorStoreObservationConvention;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * RAG 链路依赖装配：查询改写 ChatClient（Ollama OpenAI 兼容端点）、重排 RestClient（llama-server）、
 * Chroma 向量库（主检索集合 + 语义缓存集合）、缓存写回线程池。
 */
@Configuration
@EnableConfigurationProperties(RagProperties.class)
public class RagConfiguration {

    private static RestClient.Builder newTimeoutRestClientBuilder(Duration timeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        return RestClient.builder().requestFactory(factory);
    }

    /** 查询改写专用 ChatClient，独立超时（默认 5s），失败由调用方降级回退原始问题 */
    @Bean("rewriteChatClient")
    ChatClient rewriteChatClient(RagProperties properties) {
        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(properties.getRewrite().getBaseUrl())
                .apiKey("ollama")
                .restClientBuilder(newTimeoutRestClientBuilder(properties.getRewrite().getTimeout()))
                .build();
        OpenAiChatModel chatModel = OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(properties.getRewrite().getModel())
                        .temperature(properties.getRewrite().getTemperature())
                        .build())
                .build();
        return ChatClient.builder(chatModel).build();
    }

    /** 重排专用 RestClient，超时默认 10s */
    @Bean("rerankRestClient")
    RestClient rerankRestClient(RagProperties properties) {
        return newTimeoutRestClientBuilder(properties.getRerank().getTimeout())
                .baseUrl(properties.getRerank().getBaseUrl())
                .build();
    }

    /**
     * 主检索向量库（ragadb_papers）。显式重建的原因：新增 qaCacheVectorStore 后，
     * ChromaVectorStoreAutoConfiguration 的 @ConditionalOnMissingBean(VectorStore) 会整体退避，
     * 必须在此按自动配置的同等参数重建主 store，否则主检索集合丢失。
     */
    @Bean
    @Primary
    ChromaVectorStore vectorStore(EmbeddingModel embeddingModel,
                                  ChromaApi chromaApi,
                                  ChromaVectorStoreProperties chromaProperties,
                                  ObjectProvider<ObservationRegistry> observationRegistry,
                                  ObjectProvider<VectorStoreObservationConvention> observationConvention,
                                  ObjectProvider<BatchingStrategy> batchingStrategy) {
        return ChromaVectorStore.builder(chromaApi, embeddingModel)
                .collectionName(chromaProperties.getCollectionName())
                .initializeSchema(chromaProperties.isInitializeSchema())
                .observationRegistry(observationRegistry.getIfUnique(() -> ObservationRegistry.NOOP))
                .customObservationConvention(observationConvention.getIfAvailable(() -> null))
                .batchingStrategy(batchingStrategy.getIfAvailable(TokenCountBatchingStrategy::new))
                .build();
    }

    /** 语义缓存向量库：只存「问题向量 → redis_key」映射，答案值存 Redis */
    @Bean("qaCacheVectorStore")
    ChromaVectorStore qaCacheVectorStore(EmbeddingModel embeddingModel, ChromaApi chromaApi,
                                         RagProperties properties) {
        return ChromaVectorStore.builder(chromaApi, embeddingModel)
                .tenantName(ChromaApiConstants.DEFAULT_TENANT_NAME)
                .databaseName(ChromaApiConstants.DEFAULT_DATABASE_NAME)
                .collectionName(properties.getCache().getCollectionName())
                .initializeSchema(true)
                .initializeImmediately(true)
                .batchingStrategy(new TokenCountBatchingStrategy())
                .build();
    }

    /** 语义缓存写回线程池：doneFlux 完成后异步写，不阻塞 SSE 响应 */
    @Bean("ragCacheWriteExecutor")
    ExecutorService ragCacheWriteExecutor() {
        return Executors.newSingleThreadExecutor();
    }
}
