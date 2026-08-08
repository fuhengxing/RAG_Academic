package com.ai.ragadb.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * RAG 检索链路配置（app.rag.*）。
 * 总开关 enabled=false 时，问答完全走旧的纯向量检索路径。
 */
@Data
@ConfigurationProperties(prefix = "app.rag")
public class RagProperties {

    private boolean enabled = true;

    /** 查询改写（Ollama qwen2.5-instruct） */
    private Rewrite rewrite = new Rewrite();

    /** BM25 关键词检索 */
    private Bm25 bm25 = new Bm25();

    /** 向量检索 */
    private Vector vector = new Vector();

    /** RRF 融合 */
    private Fusion fusion = new Fusion();

    /** 重排（llama.cpp llama-server 跑 qwen3-reranker） */
    private Rerank rerank = new Rerank();

    /** 级联短路：粗排（RRF 双路共识）高置信时跳过重排 */
    private Cascade cascade = new Cascade();

    /** 语义缓存：相同/近似问题直接返回缓存答案 */
    private Cache cache = new Cache();

    /** 评测（golden 数据集 + 指标） */
    private Eval eval = new Eval();

    @Data
    public static class Rewrite {
        private boolean enabled = true;
        /** 双语改写：同时输出中文/英文查询并双路检索，兼容中英文混存的文献库 */
        private boolean dualLanguage = true;
        private String baseUrl = "http://localhost:11434";
        private String model = "qwen2.5-instruct:latest";
        /** 低温提升"两行格式"遵从度（1.8B 模型高温下常输出单行或回显要求） */
        private double temperature = 0.2;
        private Duration timeout = Duration.ofSeconds(5);
        private int maxHistoryRounds = 3;
        private Duration cacheTtl = Duration.ofMinutes(30);
    }

    @Data
    public static class Bm25 {
        private boolean enabled = true;
        private double k1 = 1.5;
        private double b = 0.75;
        private int topK = 15;
        /** 索引构建后在内存中的最长存活时间，兜底写路径漏失效的场景 */
        private Duration indexTtl = Duration.ofHours(1);
    }

    @Data
    public static class Vector {
        private int topK = 15;
        private double threshold = 0.2;
    }

    @Data
    public static class Fusion {
        /** RRF 常数 k */
        private int k = 60;
        /** 融合后送入重排的候选数 */
        private int topK = 10;
    }

    @Data
    public static class Rerank {
        private boolean enabled = true;
        private String baseUrl = "http://127.0.0.1:8081";
        private String model = "qwen3-reranker";
        /** 重排后进入 LLM 上下文的块数 */
        private int topN = 6;
        private Duration timeout = Duration.ofSeconds(60);
        /** 单个候选块送入重排的最大字符数 */
        private int maxDocChars = 1000;
    }

    @Data
    public static class Cascade {
        private boolean enabled = true;
        /**
         * RRF 融合 top1 分数阈值（k=60）：单列表独有 ≤ 1/61≈0.0164，
         * 双路（BM25+向量）都进前 3 的共识 ≥ 2/63≈0.0317，0.032 可严格区分双路共识与单路独有。
         */
        private double rrfScoreThreshold = 0.032;
    }

    @Data
    public static class Cache {
        private boolean enabled = true;
        /** 语义缓存的 Chroma 集合名（只存问题向量与 redis_key 映射，答案存 Redis） */
        private String collectionName = "ragadb_qa_cache";
        /** 语义命中相似度阈值。依据 text-embedding-3-large 的余弦分布校准：同义改写 0.76-0.81、不同问题 <0.62，0.75 可安全分隔 */
        private double similarityThreshold = 0.75;
        /** 缓存答案在 Redis 的存活时间 */
        private Duration redisTtl = Duration.ofHours(24);
    }

    @Data
    public static class Eval {
        private boolean enabled = true;
        /** golden 数据集资源路径 */
        private String datasetPath = "rag-eval/golden-set.json";
        /** 召回指标中的 K（与重排 topN 对应） */
        private int recallK = 6;
    }
}
