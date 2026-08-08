package com.ai.ragadb.service.impl;

import com.ai.ragadb.constants.DocumentStatus;
import com.ai.ragadb.domain.dto.ChatStreamRequestDTO;
import com.ai.ragadb.domain.po.Conversation;
import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.po.Message;
import com.ai.ragadb.domain.po.RagRetrievalLog;
import com.ai.ragadb.domain.vo.CitationVO;
import com.ai.ragadb.mapper.RagRetrievalLogMapper;
import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.service.RagCacheService;
import com.ai.ragadb.rag.service.RagRetrievalService;
import com.ai.ragadb.service.ChatStreamService;
import com.ai.ragadb.service.ConversationService;
import com.ai.ragadb.service.DocumentService;
import com.ai.ragadb.service.KnowledgeBaseService;
import com.ai.ragadb.service.MessageService;
import com.ai.ragadb.utils.JsonUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;

import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class ChatStreamServiceImpl implements ChatStreamService {

    private static final int TOP_K = 6;
    private static final double SIMILARITY_THRESHOLD = 0.2;
    private static final int HISTORY_LIMIT = 20;
    private static final int SNIPPET_CHARS = 200;
    /** 匹配 [n] 引用标记，排除 markdown 链接 [n](url) */
    private static final Pattern CITE_PATTERN = Pattern.compile("\\[(\\d+)\\](?!\\()");

    private final ConversationService conversationService;
    private final DocumentService documentService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final MessageService messageService;
    private final VectorStore vectorStore;
    private final ObjectMapper objectMapper;
    private final RagRetrievalService ragRetrievalService;
    private final RagCacheService ragCacheService;
    private final RagProperties ragProperties;
    private final RagRetrievalLogMapper ragRetrievalLogMapper;
    private final Timer ttftTimer;
    private final Timer cacheHitTtftTimer;

    @Qualifier("ragChatClient")
    private final ChatClient ragChatClient;

    public ChatStreamServiceImpl(ConversationService conversationService,
                                 DocumentService documentService,
                                 KnowledgeBaseService knowledgeBaseService,
                                 MessageService messageService,
                                 VectorStore vectorStore,
                                 ObjectMapper objectMapper,
                                 RagRetrievalService ragRetrievalService,
                                 RagCacheService ragCacheService,
                                 RagProperties ragProperties,
                                 RagRetrievalLogMapper ragRetrievalLogMapper,
                                 @Qualifier("ragChatClient") ChatClient ragChatClient,
                                 MeterRegistry meterRegistry) {
        this.conversationService = conversationService;
        this.documentService = documentService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.messageService = messageService;
        this.vectorStore = vectorStore;
        this.objectMapper = objectMapper;
        this.ragRetrievalService = ragRetrievalService;
        this.ragCacheService = ragCacheService;
        this.ragProperties = ragProperties;
        this.ragRetrievalLogMapper = ragRetrievalLogMapper;
        this.ragChatClient = ragChatClient;
        this.ttftTimer = meterRegistry.timer("rag_ttft_seconds", "mode", "cache-miss");
        this.cacheHitTtftTimer = meterRegistry.timer("rag_ttft_seconds", "mode", "cache-hit");
    }

    @Override
    public Flux<ServerSentEvent<String>> stream(Long userId, ChatStreamRequestDTO dto) {
        long reqStart = System.nanoTime();
        Conversation conv = conversationService.requireOwned(userId, dto.getConversationId());

        // 1. 确定检索范围与过滤器
        String filterExpression;
        RagRetrievalService.RagScope scope;
        if (conv.getDocumentId() != null) {
            com.ai.ragadb.domain.po.Document doc = documentService.requireOwned(userId, conv.getDocumentId());
            if (!DocumentStatus.READY.equals(doc.getStatus())) {
                throw new RuntimeException("文献尚未就绪，请先完成切块审核与索引");
            }
            filterExpression = "user_id == '" + userId + "' && document_id == '" + doc.getPdfId() + "'";
            scope = new RagRetrievalService.RagScope(true, doc.getKnowledgeBaseId(), doc.getId(),
                    doc.getPdfId(), filterExpression);
        } else if (conv.getKnowledgeBaseId() != null) {
            knowledgeBaseService.get(userId, conv.getKnowledgeBaseId());
            filterExpression = "user_id == '" + userId + "' && knowledge_base_id == '" + conv.getKnowledgeBaseId() + "'";
            scope = new RagRetrievalService.RagScope(false, conv.getKnowledgeBaseId(), null, null, filterExpression);
        } else {
            throw new RuntimeException("会话范围无效");
        }

        String question = dto.getContent();

        // 2. 语义缓存命中检查：命中直接返回缓存答案（跳过历史/检索/LLM 生成）
        if (ragProperties.isEnabled() && ragProperties.getCache().isEnabled()) {
            Optional<RagCacheService.CacheLookup> cached = ragCacheService.lookup(userId, scope, question);
            if (cached.isPresent()) {
                return cacheHitFlux(userId, conv, question, cached.get(), reqStart);
            }
        }

        // 3. 载入历史消息（不含当前问题）
        List<org.springframework.ai.chat.messages.Message> history = loadHistory(conv.getId());

        // 4. 保存用户消息
        Message userMessage = messageService.save(userId, conv.getId(), "user", question, null);

        // 4. 混合检索（总开关关闭时走旧的纯向量路径，便于 A/B 对比）
        final List<RagRetrievalService.ScoredChunk> scoredChunks;
        final RagRetrievalService.RagRetrievalResult ragResult;
        try {
            if (ragProperties.isEnabled()) {
                ragResult = ragRetrievalService.retrieve(userId, conv.getId(), scope, question, history);
                scoredChunks = ragResult.chunks();
            } else {
                ragResult = null;
                scoredChunks = legacyVectorSearch(filterExpression, question);
            }
        } catch (Exception e) {
            log.error("检索失败 conversationId={}", conv.getId(), e);
            return Flux.just(errorEvent("检索服务暂不可用，请稍后再试"));
        }

        // 5. 组装编号上下文与引用来源（KB 范围做防御性过滤：仅保留 READY 文献）
        List<String> pdfIds = new ArrayList<>();
        for (RagRetrievalService.ScoredChunk hit : scoredChunks) {
            if (hit.pdfId() != null && !hit.pdfId().isBlank()) {
                pdfIds.add(hit.pdfId());
            }
        }
        Map<String, com.ai.ragadb.domain.po.Document> pdfToDoc = resolveDocuments(pdfIds);
        List<CitationVO> sources = new ArrayList<>();
        StringBuilder contextBlock = new StringBuilder();
        int index = 1;
        for (RagRetrievalService.ScoredChunk hit : scoredChunks) {
            com.ai.ragadb.domain.po.Document doc = pdfToDoc.get(hit.pdfId());
            if (doc == null || !DocumentStatus.READY.equals(doc.getStatus())) {
                continue;
            }
            String name = hit.documentName() != null && !hit.documentName().isBlank()
                    ? hit.documentName() : doc.getOriginalName();
            String snippet = trim(hit.content(), SNIPPET_CHARS);

            sources.add(new CitationVO()
                    .setIndex(index)
                    .setDocumentId(doc.getId())
                    .setPdfId(doc.getPdfId())
                    .setChunkId(hit.chunkId())
                    .setDocumentName(name)
                    .setPageNumber(hit.pageNumber())
                    .setSectionPath(hit.sectionPath() != null ? hit.sectionPath() : "")
                    .setSnippet(snippet));
            // 上下文块给全文（截断会丢关键信息），snippet 仅用于前端展示
            contextBlock.append("[").append(index).append("] 《").append(name).append("》")
                    .append(hit.pageNumber() != null ? " 第" + hit.pageNumber() + "页" : "")
                    .append(hit.sectionPath() != null && !hit.sectionPath().isBlank() ? " · " + hit.sectionPath() : "")
                    .append(":\n").append(hit.content()).append("\n\n");
            index++;
        }
        String sourcesJson = JsonUtils.write(sources);

        // 6. 流式回答 + 完成时持久化
        List<String> collector = Collections.synchronizedList(new ArrayList<>());
        AtomicLong ttftMs = new AtomicLong(-1);
        Flux<ServerSentEvent<String>> contentFlux = ragChatClient.prompt()
                .messages(history)
                .user(question + "\n\n【检索上下文】\n"
                        + (contextBlock.isEmpty() ? "（未检索到相关内容）" : contextBlock))
                .stream()
                .content()
                .doOnNext(delta -> {
                    collector.add(delta);
                    // 首条 delta 到达时间 - 请求进入时间 = TTFT
                    if (ttftMs.compareAndSet(-1, (System.nanoTime() - reqStart) / 1_000_000)) {
                        ttftTimer.record(ttftMs.get(), TimeUnit.MILLISECONDS);
                    }
                })
                .map(delta -> ServerSentEvent.<String>builder(json(Map.of("c", delta)))
                        .event("delta")
                        .build());

        Flux<ServerSentEvent<String>> doneFlux = Flux.defer(() -> {
            String fullContent = String.join("", collector);
            try {
                Message assistant = messageService.save(userId, conv.getId(), "assistant", fullContent, sourcesJson);
                // 从回答中解析实际引用的 [n] 并持久化
                List<CitationVO> cited = extractCitedSources(fullContent, sources);
                messageService.saveCitations(userId, assistant.getId(), cited);
                // 检索诊断落库（可观测性）
                if (ragResult != null) {
                    saveRetrievalLog(userId, conv.getId(), userMessage.getId(), assistant.getId(),
                            question, ragResult, ttftMs.get());
                }
                // 语义缓存写回（异步，不阻塞 SSE）
                ragCacheService.storeAsync(userId, scope, question, fullContent, sources, cited);
                return Flux.just(ServerSentEvent.<String>builder(json(Map.of("messageId", assistant.getId())))
                        .event("done")
                        .build());
            } catch (Exception e) {
                log.error("助手消息持久化失败 conversationId={}", conv.getId(), e);
                return Flux.just(errorEvent("回答生成失败，请重试"));
            }
        });

        return Flux.concat(
                Flux.just(ServerSentEvent.<String>builder(sourcesJson).event("sources").build()),
                contentFlux,
                doneFlux)
                .onErrorResume(e -> {
                    log.error("流式问答异常 conversationId={}", conv.getId(), e);
                    return Flux.just(errorEvent("服务异常，请稍后再试"));
                });
    }

    /** 语义缓存命中：直接 SSE（sources → delta 整段答案 → done），消息与引用照常落库 */
    private Flux<ServerSentEvent<String>> cacheHitFlux(Long userId, Conversation conv, String question,
                                                       RagCacheService.CacheLookup cached, long reqStart) {
        RagCacheService.CacheEntry entry = cached.entry();
        String sourcesJson = JsonUtils.write(entry.sources());
        try {
            Message userMessage = messageService.save(userId, conv.getId(), "user", question, null);
            Message assistant = messageService.save(userId, conv.getId(), "assistant", entry.content(), sourcesJson);
            messageService.saveCitations(userId, assistant.getId(), entry.cited());
            long ttftMs = (System.nanoTime() - reqStart) / 1_000_000;
            cacheHitTtftTimer.record(ttftMs, TimeUnit.MILLISECONDS);
            saveRetrievalLog(userId, conv.getId(), userMessage.getId(), assistant.getId(), question,
                    cached.level(), ttftMs);
            return Flux.concat(
                    Flux.just(ServerSentEvent.<String>builder(sourcesJson).event("sources").build()),
                    Flux.just(ServerSentEvent.<String>builder(json(Map.of("c", entry.content())))
                            .event("delta").build()),
                    Flux.just(ServerSentEvent.<String>builder(json(Map.of("messageId", assistant.getId())))
                            .event("done").build()));
        } catch (Exception e) {
            log.error("缓存命中处理失败 conversationId={} err={}", conv.getId(), e.getMessage());
            return Flux.just(errorEvent("回答生成失败，请重试"));
        }
    }

    /** 旧的纯向量检索路径（app.rag.enabled=false 时启用） */
    private List<RagRetrievalService.ScoredChunk> legacyVectorSearch(String filterExpression, String question) {
        List<org.springframework.ai.document.Document> hits = vectorStore.similaritySearch(SearchRequest.builder()
                .query(question)
                .topK(TOP_K)
                .similarityThreshold(SIMILARITY_THRESHOLD)
                .filterExpression(filterExpression)
                .build());
        List<RagRetrievalService.ScoredChunk> result = new ArrayList<>(hits.size());
        for (org.springframework.ai.document.Document hit : hits) {
            Map<String, Object> md = hit.getMetadata();
            Long chunkId = parseChunkId(md.get("chunk_id"));
            Integer page = md.get("page_number") instanceof Number n ? n.intValue() : null;
            String sectionPath = String.valueOf(md.getOrDefault("section_path", ""));
            if ("null".equals(sectionPath)) {
                sectionPath = "";
            }
            result.add(new RagRetrievalService.ScoredChunk(chunkId,
                    String.valueOf(md.getOrDefault("document_id", "")),
                    String.valueOf(md.getOrDefault("document_name", "")),
                    page, sectionPath, hit.getText()));
        }
        return result;
    }

    private Map<String, com.ai.ragadb.domain.po.Document> resolveDocuments(List<String> pdfIds) {
        Map<String, com.ai.ragadb.domain.po.Document> map = new HashMap<>();
        if (pdfIds.isEmpty()) {
            return map;
        }
        for (com.ai.ragadb.domain.po.Document doc : documentService.listByPdfIds(pdfIds)) {
            map.put(doc.getPdfId(), doc);
        }
        return map;
    }

    private List<org.springframework.ai.chat.messages.Message> loadHistory(Long conversationId) {
        List<Message> recent = messageService.loadRecent(conversationId, HISTORY_LIMIT);
        List<org.springframework.ai.chat.messages.Message> result = new ArrayList<>();
        for (Message m : recent) {
            if ("user".equals(m.getRole())) {
                result.add(new UserMessage(m.getContent()));
            } else if ("assistant".equals(m.getRole())) {
                result.add(new AssistantMessage(m.getContent()));
            }
        }
        return result;
    }

    private List<CitationVO> extractCitedSources(String content, List<CitationVO> sources) {
        if (content == null || content.isBlank() || sources.isEmpty()) {
            return List.of();
        }
        Set<Integer> cited = new LinkedHashSet<>();
        Matcher matcher = CITE_PATTERN.matcher(content);
        while (matcher.find()) {
            int idx = Integer.parseInt(matcher.group(1));
            if (idx >= 1 && idx <= sources.size()) {
                cited.add(idx);
            }
        }
        List<CitationVO> result = new ArrayList<>();
        for (Integer idx : cited) {
            result.add(sources.get(idx - 1));
        }
        return result;
    }

    private ServerSentEvent<String> errorEvent(String message) {
        return ServerSentEvent.<String>builder(json(Map.of("message", message))).event("error").build();
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /** 检索诊断落库：写入 rag_retrieval_log（失败仅告警，不影响主流程） */
    private void saveRetrievalLog(Long userId, Long conversationId, Long userMessageId, Long assistantMessageId,
                                  String question, RagRetrievalService.RagRetrievalResult result, long ttftMs) {
        try {
            RagRetrievalService.RetrievalDiagnostics diag = result.diagnostics();
            if (diag == null) {
                return;
            }
            RagRetrievalLog logEntry = new RagRetrievalLog()
                    .setUserId(userId)
                    .setConversationId(conversationId)
                    .setUserMessageId(userMessageId)
                    .setAssistantMessageId(assistantMessageId)
                    .setQuestion(question)
                    .setSearchQuery(result.searchQuery())
                    .setMode(result.mode())
                    .setBm25Hits(diag.bm25ChunkIds().size())
                    .setVectorHits(diag.vectorChunkIds().size())
                    .setRrfHits(diag.rrfChunkIds().size())
                    .setRerankScoresJson(objectMapper.writeValueAsString(diag.rerankScores()))
                    .setFinalChunksJson(objectMapper.writeValueAsString(
                            result.chunks().stream().map(RagRetrievalService.ScoredChunk::chunkId).toList()))
                    .setBm25Ms((int) diag.bm25Ms())
                    .setVectorMs((int) diag.vectorMs())
                    .setRerankMs((int) diag.rerankMs())
                    .setTotalMs((int) diag.totalMs())
                    .setRrfTop1Score(diag.rrfTop1Score())
                    .setCascadeSkipped(diag.cascadeSkipped())
                    .setTtftMs(ttftMs >= 0 ? (int) ttftMs : null)
                    .setCacheHit(0);
            ragRetrievalLogMapper.insert(logEntry);
        } catch (Exception e) {
            log.warn("检索诊断落库失败 conversationId={} err={}", conversationId, e.getMessage());
        }
    }

    /** 语义缓存命中的诊断落库（完整检索环节被跳过） */
    private void saveRetrievalLog(Long userId, Long conversationId, Long userMessageId, Long assistantMessageId,
                                  String question, int cacheHit, long ttftMs) {
        try {
            RagRetrievalLog logEntry = new RagRetrievalLog()
                    .setUserId(userId)
                    .setConversationId(conversationId)
                    .setUserMessageId(userMessageId)
                    .setAssistantMessageId(assistantMessageId)
                    .setQuestion(question)
                    .setSearchQuery(question)
                    .setMode("cache-hit")
                    .setBm25Hits(0)
                    .setVectorHits(0)
                    .setRrfHits(0)
                    .setRerankScoresJson("[]")
                    .setFinalChunksJson("[]")
                    .setBm25Ms(0)
                    .setVectorMs(0)
                    .setRerankMs(0)
                    .setTotalMs((int) ttftMs)
                    .setCascadeSkipped(false)
                    .setTtftMs((int) ttftMs)
                    .setCacheHit(cacheHit);
            ragRetrievalLogMapper.insert(logEntry);
        } catch (Exception e) {
            log.warn("缓存命中诊断落库失败 conversationId={} err={}", conversationId, e.getMessage());
        }
    }

    /** Chroma 返回的 chunk_id 可能是 Number 也可能是 "910" / "910.0" 形式的字符串 */
    private Long parseChunkId(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.endsWith(".0") ? s.substring(0, s.length() - 2) : s);
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }
}
