package com.ai.ragadb.rag.service.impl;

import com.ai.ragadb.constants.RedisKeyConstants;
import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.service.QueryRewriteService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * 改写失败（Ollama 不可用/超时/空输出）一律回退：主查询用原始问题、副查询置空（退化为单语检索），
 * 不影响问答主流程，仅降低检索召回质量。
 */
@Slf4j
@Service
public class QueryRewriteServiceImpl implements QueryRewriteService {

    private static final String SYSTEM_PROMPT = """
            你是学术文献检索助手。请根据对话历史，把用户最新问题改写成两行检索查询：
            第一行：中文查询（补全指代、提取核心关键词，保持中文）；
            第二行：英文查询（与第一行内容对应的英文翻译，提取核心关键词）。
            要求：
            1. 将指代词（如"它"、"该模型"、"上述方法"、"this"）替换为具体的实体名称；
            2. 补全因省略而不完整的信息；
            3. 只输出两行查询本身，不要解释、编号、引号或任何前缀，也不要复述本条要求；
            4. 严禁输出"请"、"帮我"、"搜索"、"查询"、"相关信息"等请求或指令用语；
            5. 每行控制在 100 字以内。
            历史消息仅用于消解指代，改写必须围绕当前问题，不要引入与当前问题无关的历史内容。
            如果问题本身已完整清晰，直接输出改写后的中文一行和英文一行。
            """;

    private final ChatClient rewriteChatClient;
    private final RagProperties properties;
    private final StringRedisTemplate stringRedisTemplate;
    private final Counter cacheHitCounter;
    private final Counter fallbackCounter;

    public QueryRewriteServiceImpl(@Qualifier("rewriteChatClient") ChatClient rewriteChatClient,
                                   RagProperties properties,
                                   StringRedisTemplate stringRedisTemplate,
                                   MeterRegistry meterRegistry) {
        this.rewriteChatClient = rewriteChatClient;
        this.properties = properties;
        this.stringRedisTemplate = stringRedisTemplate;
        this.cacheHitCounter = meterRegistry.counter("rag_rewrite_cache_hit_total");
        this.fallbackCounter = meterRegistry.counter("rag_retrieval_degradation_total", "phase", "rewrite");
    }

    @Override
    public RewriteResult rewrite(Long userId, Long conversationId, String question, List<Message> history) {
        if (!properties.getRewrite().isEnabled() || question == null || question.isBlank()) {
            return fallback(question);
        }
        boolean cjk = containsCjk(question);
        String cacheKey = cacheKey(userId, question, history);
        String cached = stringRedisTemplate.opsForValue().get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            RewriteResult fromCache = parse(cached, question, cjk);
            if (fromCache != null) {
                cacheHitCounter.increment();
                return fromCache;
            }
        }
        try {
            String output = doRewrite(question, history);
            RewriteResult result = parse(output, question, cjk);
            if (result == null) {
                log.warn("查询改写输出解析失败，回退原始问题 convId={} output={}", conversationId, truncate(output, 200));
                fallbackCounter.increment();
                return fallback(question);
            }
            stringRedisTemplate.opsForValue().set(cacheKey, result.zh() + "\n" + result.en(), properties.getRewrite().getCacheTtl());
            return result;
        } catch (Exception e) {
            log.warn("查询改写失败，回退原始问题 convId={} err={}", conversationId, e.getMessage());
            fallbackCounter.increment();
            return fallback(question);
        }
    }

    private String doRewrite(String question, List<Message> history) {
        int rounds = properties.getRewrite().getMaxHistoryRounds();
        StringBuilder userContent = new StringBuilder();
        if (history != null && !history.isEmpty()) {
            userContent.append("【对话历史】\n");
            List<Message> recent = history.size() <= rounds * 2
                    ? history
                    : history.subList(history.size() - rounds * 2, history.size());
            for (Message m : recent) {
                String role = "user".equals(m.getMessageType().getValue()) ? "用户" : "助手";
                userContent.append(role).append("：").append(truncate(m.getText(), 120)).append('\n');
            }
            userContent.append('\n');
        }
        userContent.append("【当前问题】\n").append(question);

        return rewriteChatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(userContent.toString())
                .call()
                .content();
    }

    /** prompt 要求文本的特征词：改写输出若命中 ≥2 个视为模型回显要求（垃圾输出），按失败处理 */
    private static final Set<String> PROMPT_ECHO_MARKERS = Set.of(
            "补全指代", "提取核心", "英文翻译", "检索查询", "第一行", "第二行", "对应的英文", "保持中文");

    /**
     * 解析模型输出为双语查询。1.8B 模型对"两行"格式遵从不稳定：
     * 可能换行/分号分隔、行序颠倒、回显 prompt 要求——按行内容语言归类（不依赖行序），
     * 回显垃圾行直接丢弃。
     */
    private RewriteResult parse(String output, String question, boolean cjkQuestion) {
        if (output == null || output.isBlank()) {
            return null;
        }
        String normalized = output
                .replaceAll("[；;]", "\n")
                .replaceAll("(第[一二三四五六七八九十百\\d]+行)", "\n$1")
                .replaceAll("\\n+", "\n");
        String zh = null;
        String en = null;
        for (String raw : normalized.lines().map(QueryRewriteServiceImpl::cleanLine).toList()) {
            if (raw.isBlank() || isPromptEcho(raw)) {
                continue;
            }
            if (containsCjk(raw)) {
                if (zh == null) {
                    zh = raw;
                }
            } else if (en == null) {
                en = raw;
            }
        }
        if (zh == null && en == null) {
            return null;
        }
        // 主查询为空时回退原问题，保证主路可用
        if (cjkQuestion) {
            return new RewriteResult(zh == null ? question : zh, en);
        }
        return new RewriteResult(zh, en == null ? question : en);
    }

    private static boolean isPromptEcho(String line) {
        int hits = 0;
        for (String marker : PROMPT_ECHO_MARKERS) {
            if (line.contains(marker)) {
                hits++;
            }
        }
        return hits >= 2;
    }

    private static String cleanLine(String line) {
        String t = line.trim();
        t = t.replaceFirst("^(第[一二三四五六七八九十百\\d]+行)\\s*[:：,，.、-]?\\s*", "");
        for (String marker : new String[]{"中文检索查询", "英文检索查询", "中文查询", "英文查询", "中文", "英文"}) {
            int idx = t.indexOf(marker);
            if (idx >= 0 && idx <= 12) {
                String tail = t.substring(idx + marker.length()).trim();
                tail = tail.replaceFirst("^(为|是|查询为|的是)?\\s*[:：,，.、-]?\\s*", "");
                t = tail;
                break;
            }
        }
        t = t.replaceAll("^[`\"'“”‘’]+|[`\"'“”‘’]+$", "").trim();
        return t;
    }

    private static RewriteResult fallback(String question) {
        return containsCjk(question) ? new RewriteResult(question, null) : new RewriteResult(null, question);
    }

    /** 问题含中文字符判定为主中文 */
    private static boolean containsCjk(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.UnicodeScript.of(text.charAt(i)) == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    private static String truncate(String text, int max) {
        return text == null ? "" : (text.length() <= max ? text : text.substring(0, max) + "…");
    }

    private String cacheKey(Long userId, String question, List<Message> history) {
        StringBuilder sb = new StringBuilder(question);
        if (history != null) {
            for (Message m : history) {
                sb.append('|').append(m.getText());
            }
        }
        return RedisKeyConstants.RAG_REWRITE_PREFIX + userId + ":" + md5(sb.toString());
    }

    private String md5(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return String.valueOf(input.hashCode());
        }
    }
}
