package com.ai.ragadb.service.impl;

import com.ai.ragadb.constants.MetadataSource;
import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.po.DocumentChunk;
import com.ai.ragadb.domain.vo.DocumentVO;
import com.ai.ragadb.mapper.DocumentChunkMapper;
import com.ai.ragadb.mapper.DocumentMapper;
import com.ai.ragadb.prompts.RagPrompts;
import com.ai.ragadb.service.DocumentService;
import com.ai.ragadb.service.MetadataExtractionService;
import com.ai.ragadb.utils.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class MetadataExtractionServiceImpl implements MetadataExtractionService {

    private static final int MAX_INPUT_CHARS = 8000;
    private static final Pattern JSON_BLOCK = Pattern.compile("\\{[\\s\\S]*\\}");

    private final DocumentService documentService;
    private final DocumentChunkMapper documentChunkMapper;
    private final DocumentMapper documentMapper;
    private final ObjectMapper objectMapper;

    @Qualifier("metadataChatClient")
    private final ChatClient metadataChatClient;

    @Override
    public DocumentVO extract(Long userId, Long docId) {
        Document doc = documentService.requireOwned(userId, docId);

        // 取按页码排序的前 ~8000 字（通常覆盖首页：标题/作者/摘要）
        String input = collectFirstPages(docId);
        if (input.isBlank()) {
            throw new RuntimeException("文献暂无可提取文本，请确认已解析成功");
        }

        try {
            String content = metadataChatClient.prompt()
                    .user(input.substring(0, Math.min(input.length(), MAX_INPUT_CHARS)))
                    .call()
                    .content();
            JsonNode root = parseJson(content);
            documentMapper.updateMetadata(
                    docId,
                    root.path("title").asText(""),
                    JsonUtils.write(textList(root, "authors")),
                    root.path("abstract").asText(""),
                    JsonUtils.write(textList(root, "keywords")),
                    root.path("journal").asText(""),
                    root.path("year").isNull() ? null : root.path("year").asInt(),
                    MetadataSource.LLM);
            log.info("元数据抽取完成 documentId={}", docId);
        } catch (Exception e) {
            // LLM 抽取失败不阻断流程：保留上传时的文件名标题（metadata_source=FILENAME）
            log.warn("元数据抽取失败 documentId={}, 回退文件名标题", docId, e);
            throw new RuntimeException("元数据抽取失败，已保留文件名作为标题");
        }
        return documentService.getDetail(userId, docId);
    }

    private String collectFirstPages(Long docId) {
        StringBuilder sb = new StringBuilder();
        List<DocumentChunk> chunks = documentChunkMapper.selectByDocumentId(docId);
        for (DocumentChunk chunk : chunks) {
            if (sb.length() >= MAX_INPUT_CHARS) {
                break;
            }
            if (chunk.getContent() != null) {
                sb.append(chunk.getContent()).append("\n");
            }
        }
        return sb.toString();
    }

    private JsonNode parseJson(String content) throws Exception {
        if (content == null) {
            throw new RuntimeException("模型未返回内容");
        }
        Matcher matcher = JSON_BLOCK.matcher(content);
        if (!matcher.find()) {
            throw new RuntimeException("模型未返回合法JSON");
        }
        return objectMapper.readTree(matcher.group());
    }

    private List<String> textList(JsonNode node, String field) {
        List<String> list = new ArrayList<>();
        JsonNode arr = node.path(field);
        if (arr.isArray()) {
            arr.forEach(item -> {
                if (item.isTextual() && !item.asText().isBlank()) {
                    list.add(item.asText());
                }
            });
        }
        return list;
    }
}
