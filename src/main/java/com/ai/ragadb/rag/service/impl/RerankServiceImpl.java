package com.ai.ragadb.rag.service.impl;

import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.service.RerankService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class RerankServiceImpl implements RerankService {

    private final RestClient rerankRestClient;
    private final RagProperties properties;
    private final ObjectMapper objectMapper;

    public RerankServiceImpl(@Qualifier("rerankRestClient") RestClient rerankRestClient,
                             RagProperties properties,
                             ObjectMapper objectMapper) {
        this.rerankRestClient = rerankRestClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<Scored> rerank(String query, List<String> documents, int topN) {
        if (!properties.getRerank().isEnabled() || query == null || documents == null || documents.isEmpty()) {
            return List.of();
        }
        int maxChars = properties.getRerank().getMaxDocChars();
        List<String> truncated = new ArrayList<>(documents.size());
        for (String doc : documents) {
            truncated.add(doc.length() <= maxChars ? doc : doc.substring(0, maxChars));
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("model", properties.getRerank().getModel());
            body.put("query", query);
            body.put("documents", truncated);

            String response = rerankRestClient.post()
                    .uri("/v1/rerank")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(response);
            JsonNode results = root.path("results");
            List<Scored> scored = new ArrayList<>();
            for (JsonNode node : results) {
                scored.add(new Scored(node.path("index").asInt(), node.path("relevance_score").asDouble()));
            }
            scored.sort(Comparator.comparingDouble(Scored::score).reversed());
            return scored.size() <= topN ? scored : scored.subList(0, topN);
        } catch (Exception e) {
            log.warn("重排失败，降级为融合分数排序 err={}", e.getMessage());
            return List.of();
        }
    }
}
