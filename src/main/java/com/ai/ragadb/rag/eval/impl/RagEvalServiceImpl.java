package com.ai.ragadb.rag.eval.impl;

import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.po.RagEvalRun;
import com.ai.ragadb.mapper.RagEvalRunMapper;
import com.ai.ragadb.prompts.RagJudgePrompts;
import com.ai.ragadb.rag.RagRetrievalParams;
import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.eval.RagEvalModel;
import com.ai.ragadb.rag.eval.RagEvalModel.Case;
import com.ai.ragadb.rag.eval.RagEvalModel.CaseResult;
import com.ai.ragadb.rag.eval.RagEvalModel.ConfigOverride;
import com.ai.ragadb.rag.eval.RagEvalModel.EvalDataset;
import com.ai.ragadb.rag.eval.RagEvalModel.EvalReport;
import com.ai.ragadb.rag.eval.RagEvalModel.EvalRequest;
import com.ai.ragadb.rag.eval.RagEvalModel.RerankScoreItem;
import com.ai.ragadb.rag.eval.RagEvalService;
import com.ai.ragadb.rag.service.RagRetrievalService;
import com.ai.ragadb.rag.service.RagRetrievalService.RagScope;
import com.ai.ragadb.rag.service.RagRetrievalService.ScoredChunk;
import com.ai.ragadb.service.DocumentService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class RagEvalServiceImpl implements RagEvalService {

    private static final Pattern JSON_FRAGMENT = Pattern.compile("\\{.*}");

    private final RagProperties properties;
    private final RagRetrievalService ragRetrievalService;
    private final DocumentService documentService;
    private final RagEvalRunMapper ragEvalRunMapper;
    private final ChatClient ragChatClient;
    private final ObjectMapper objectMapper;

    public RagEvalServiceImpl(RagProperties properties,
                              RagRetrievalService ragRetrievalService,
                              DocumentService documentService,
                              RagEvalRunMapper ragEvalRunMapper,
                              @Qualifier("ragChatClient") ChatClient ragChatClient,
                              ObjectMapper objectMapper) {
        this.properties = properties;
        this.ragRetrievalService = ragRetrievalService;
        this.documentService = documentService;
        this.ragEvalRunMapper = ragEvalRunMapper;
        this.ragChatClient = ragChatClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<EvalReport> run(Long userId, EvalRequest request) {
        EvalDataset dataset = loadDataset(request.datasetName());
        List<RagEvalModel.Case> cases = slice(request, dataset);
        boolean evaluateAnswer = request.evaluateAnswer() == null || request.evaluateAnswer();
        List<ConfigOverride> configs = request.configs() == null || request.configs().isEmpty()
                ? List.of(new ConfigOverride("default", null, null, null, null, null, null, null))
                : request.configs();

        List<EvalReport> reports = new ArrayList<>(configs.size());
        for (ConfigOverride config : configs) {
            reports.add(runConfig(userId, dataset, cases, config, evaluateAnswer));
        }
        return reports;
    }

    private List<RagEvalModel.Case> slice(EvalRequest request, EvalDataset dataset) {
        List<RagEvalModel.Case> cases = dataset.cases();
        if (request.start() == null && request.end() == null) {
            return cases;
        }
        int start = request.start() == null ? 0 : Math.max(0, request.start());
        int end = request.end() == null ? cases.size() : Math.min(cases.size(), request.end());
        if (start >= end) {
            throw new RuntimeException("评测切片无效: start=" + start + " end=" + end);
        }
        return cases.subList(start, end);
    }

    private EvalReport runConfig(Long userId, EvalDataset dataset, List<RagEvalModel.Case> datasetCases,
                                 ConfigOverride config, boolean evaluateAnswer) {
        long started = System.nanoTime();
        String configKey = config.key() == null || config.key().isBlank() ? "default" : config.key();
        RagScope scope = resolveScope(userId, dataset);
        RagRetrievalParams params = buildParams(config);

        int recallK = properties.getEval().getRecallK();
        List<CaseResult> details = new ArrayList<>(datasetCases.size());
        for (Case caseItem : datasetCases) {
            details.add(runCase(userId, caseItem, scope, params, recallK, evaluateAnswer));
        }

        Double recallKAvg = avg(details.stream().map(CaseResult::recallK).toList());
        Double mrrAvg = avg(details.stream().map(CaseResult::mrr).toList());
        Double precisionAvg = avg(details.stream().map(CaseResult::precisionK).toList());
        Double faithfulnessAvg = avgInt(details.stream().map(CaseResult::faithfulness).toList());
        Double relevanceAvg = avgInt(details.stream().map(CaseResult::relevance).toList());
        long totalMs = (System.nanoTime() - started) / 1_000_000;

        EvalReport report = new EvalReport(dataset.name(), configKey, details.size(),
                recallKAvg, mrrAvg, precisionAvg, faithfulnessAvg, relevanceAvg, totalMs, details);
        persist(userId, report);
        log.info("RAG 评测完成 dataset={} config={} recall@{}={} mrr={} precision={} faithfulness={} relevance={} totalMs={}",
                dataset.name(), configKey, recallK, recallKAvg, mrrAvg, precisionAvg,
                faithfulnessAvg, relevanceAvg, totalMs);
        return report;
    }

    private CaseResult runCase(Long userId, Case caseItem, RagScope scope, RagRetrievalParams params,
                               int recallK, boolean evaluateAnswer) {
        List<Message> history = caseItem.history() == null ? List.of()
                : caseItem.history().stream()
                .map(h -> "user".equals(h.role()) ? (Message) new UserMessage(h.content())
                        : new AssistantMessage(h.content()))
                .toList();

        RagRetrievalService.RagRetrievalResult result;
        try {
            result = ragRetrievalService.retrieve(userId, null, scope, caseItem.question(), history, params);
        } catch (Exception e) {
            log.warn("评测用例检索失败 caseId={} err={}", caseItem.id(), e.getMessage());
            return new CaseResult(caseItem.id(), caseItem.question(), false, -1, 0.0, 0.0, 0.0,
                    null, null, "error", List.of(), List.of(), 0L);
        }

        List<ScoredChunk> chunks = result.chunks();
        int firstHitRank = findFirstHit(chunks, caseItem.expected());
        boolean hit = firstHitRank > 0;
        List<Long> finalChunkIds = chunks.stream().map(ScoredChunk::chunkId).filter(Objects::nonNull).toList();
        int relevantInK = countRelevant(chunks, caseItem.expected(), recallK);
        List<RerankScoreItem> rerankScores = result.diagnostics() == null ? List.of()
                : result.diagnostics().rerankScores().stream()
                .map(s -> new RerankScoreItem(s.chunkId(), s.score()))
                .toList();

        Integer faithfulness = null;
        Integer relevance = null;
        if (evaluateAnswer && hit) {
            int[] judge = judgeAnswer(caseItem.question(), history, chunks, recallK);
            faithfulness = judge[0];
            relevance = judge[1];
        }

        return new CaseResult(caseItem.id(), caseItem.question(), hit, firstHitRank,
                hit ? 1.0 : 0.0, hit ? 1.0 / firstHitRank : 0.0,
                recallK > 0 ? (double) relevantInK / recallK : 0.0,
                faithfulness, relevance, result.mode(), finalChunkIds, rerankScores,
                result.diagnostics() == null ? null : result.diagnostics().totalMs());
    }

    /** 返回第一个命中块的 1-based 排名；未命中返回 -1 */
    private int findFirstHit(List<ScoredChunk> chunks, RagEvalModel.Expected expected) {
        for (int i = 0; i < chunks.size(); i++) {
            if (matches(chunks.get(i), expected)) {
                return i + 1;
            }
        }
        return -1;
    }

    private int countRelevant(List<ScoredChunk> chunks, RagEvalModel.Expected expected, int limit) {
        int count = 0;
        for (int i = 0; i < Math.min(chunks.size(), limit); i++) {
            if (matches(chunks.get(i), expected)) {
                count++;
            }
        }
        return count;
    }

    private boolean matches(ScoredChunk chunk, RagEvalModel.Expected expected) {
        if (expected == null) {
            return false;
        }
        if (expected.chunkIds() != null && !expected.chunkIds().isEmpty()) {
            return chunk.chunkId() != null && expected.chunkIds().contains(chunk.chunkId());
        }
        if (expected.keywords() != null && !expected.keywords().isEmpty()) {
            String text = chunk.content() == null ? "" : chunk.content();
            return expected.keywords().stream().allMatch(k -> k != null && text.contains(k));
        }
        return false;
    }

    /** 生成回答并 judge 打分，返回 [faithfulness, relevance]；失败返回 [null, null] */
    private int[] judgeAnswer(String question, List<Message> history, List<ScoredChunk> chunks, int recallK) {
        try {
            String context = buildContext(chunks);
            String answer = ragChatClient.prompt()
                    .messages(history)
                    .user(question + "\n\n【检索上下文】\n" + context)
                    .call()
                    .content();
            String judgeOutput = ragChatClient.prompt()
                    .system(RagJudgePrompts.JUDGE_SYSTEM)
                    .user("【检索上下文】\n" + context + "\n\n【用户问题】\n" + question
                            + "\n\n【模型回答】\n" + answer)
                    .call()
                    .content();
            return parseJudgeOutput(judgeOutput);
        } catch (Exception e) {
            log.warn("答案评测失败，跳过该例 err={}", e.getMessage());
            return new int[]{-1, -1};
        }
    }

    private int[] parseJudgeOutput(String output) {
        if (output == null || output.isBlank()) {
            return new int[]{-1, -1};
        }
        try {
            Matcher matcher = JSON_FRAGMENT.matcher(output);
            if (matcher.find()) {
                JsonNode node = objectMapper.readTree(matcher.group());
                return new int[]{node.path("faithfulness").asInt(-1), node.path("relevance").asInt(-1)};
            }
        } catch (Exception e) {
            log.warn("judge 输出解析失败: {}", output.substring(0, Math.min(output.length(), 200)));
        }
        return new int[]{-1, -1};
    }

    private String buildContext(List<ScoredChunk> chunks) {
        StringBuilder sb = new StringBuilder();
        int index = 1;
        for (ScoredChunk c : chunks) {
            sb.append("[").append(index++).append("] 《").append(c.documentName()).append("》")
                    .append(c.pageNumber() != null ? " 第" + c.pageNumber() + "页" : "")
                    .append(c.sectionPath() != null && !c.sectionPath().isBlank() ? " · " + c.sectionPath() : "")
                    .append(":\n").append(c.content()).append("\n\n");
        }
        return sb.toString();
    }

    private RagScope resolveScope(Long userId, EvalDataset dataset) {
        RagEvalModel.Scope scope = dataset.scope();
        String filter;
        if ("DOCUMENT".equals(scope.type())) {
            Document doc = documentService.requireOwned(userId, scope.documentId());
            filter = "user_id == '" + userId + "' && document_id == '" + doc.getPdfId() + "'";
            return new RagScope(true, doc.getKnowledgeBaseId(), doc.getId(), doc.getPdfId(), filter);
        }
        filter = "user_id == '" + userId + "' && knowledge_base_id == '" + scope.knowledgeBaseId() + "'";
        return new RagScope(false, scope.knowledgeBaseId(), null, null, filter);
    }

    private RagRetrievalParams buildParams(ConfigOverride config) {
        RagRetrievalParams params = RagRetrievalParams.from(properties);
        if (config == null) {
            return params;
        }
        if (config.rewriteEnabled() != null) {
            params = params.withRewriteEnabled(config.rewriteEnabled());
        }
        if (config.dualLanguage() != null) {
            params = params.withDualLanguage(config.dualLanguage());
        }
        if (config.bm25Enabled() != null) {
            params = params.withBm25Enabled(config.bm25Enabled());
        }
        if (config.rerankEnabled() != null) {
            params = params.withRerankEnabled(config.rerankEnabled());
        }
        if (config.rerankTopN() != null) {
            params = params.withRerankTopN(config.rerankTopN());
        }
        if (config.fusionTopK() != null) {
            params = params.withFusionTopK(config.fusionTopK());
        }
        if (config.cascadeEnabled() != null) {
            params = params.withCascadeEnabled(config.cascadeEnabled());
        }
        return params;
    }

    private EvalDataset loadDataset(String datasetName) {
        try {
            String path = properties.getEval().getDatasetPath();
            String json = new String(new ClassPathResource(path).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            EvalDataset dataset = objectMapper.readValue(json, EvalDataset.class);
            if (datasetName != null && !datasetName.isBlank() && !datasetName.equals(dataset.name())) {
                throw new RuntimeException("数据集不存在: " + datasetName);
            }
            return dataset;
        } catch (Exception e) {
            throw new RuntimeException("加载评测数据集失败: " + e.getMessage(), e);
        }
    }

    private void persist(Long userId, EvalReport report) {
        try {
            ragEvalRunMapper.insert(new RagEvalRun()
                    .setDatasetName(report.datasetName())
                    .setConfigKey(report.configKey())
                    .setQuestionCount(report.questionCount())
                    .setRecallAtK(toDecimal(report.recallK()))
                    .setMrr(toDecimal(report.mrr()))
                    .setPrecisionAtK(toDecimal(report.precisionK()))
                    .setAvgFaithfulness(toDecimal(report.avgFaithfulness()))
                    .setAvgRelevance(toDecimal(report.avgRelevance()))
                    .setTotalLatencyMs(report.totalLatencyMs())
                    .setDetailJson(objectMapper.writeValueAsString(report.details())));
        } catch (Exception e) {
            log.warn("评测结果落库失败 dataset={} config={} err={}", report.datasetName(), report.configKey(), e.getMessage());
        }
    }

    private BigDecimal toDecimal(Double value) {
        if (value == null) {
            return null;
        }
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP);
    }

    private Double avg(List<Double> values) {
        List<Double> present = values.stream().filter(Objects::nonNull).toList();
        return present.isEmpty() ? null : present.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    private Double avgInt(List<Integer> values) {
        List<Integer> present = values.stream().filter(v -> v != null && v >= 1).toList();
        return present.isEmpty() ? null : present.stream().mapToInt(Integer::intValue).average().orElse(0);
    }
}
