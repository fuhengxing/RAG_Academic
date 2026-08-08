# RAG_Academic_Literature_Database - 企业级 PDF 文献 RAG 知识库

本项目是一套面向文献阅读场景的 RAG 知识库平台：上传 PDF 文献后，系统自动完成结构化解析、语义切块与向量索引，支持带引用溯源的流式问答——回答中的 `[n]` 标注可点击跳转到文献对应页码。

后端基于 **Spring Boot 3.5 + Spring AI 1.1.4**，前端为 **Vue 3 + naive-ui** 学术文献风界面（前端为独立仓库，见《快速开始》）。

## 功能特性

### 文献处理管线
- **结构化解析**：OpenDataLoader 2.5 按阅读顺序（XY-Cut）提取 PDF，识别标题 / 列表 / 表格并过滤页眉页脚，按页输出 Markdown；解析失败自动回退 PDFBox 纯文本提取
- **章节感知切块**：按 Markdown 标题层级生成章节路径（如 `3 实验设计 > 3.2 数据来源`），切块内容与检索结果均携带该路径；编号式标题（`2.1 模型结构`）有专门兜底识别，公式误标标题会被有效性过滤
- **段落原子化切块**：段落永不跨块，块间以句子级重叠衔接（1-2 句），避免语义断点；超长表格以原子块保留表头
- **人工审核**：切块内容可编辑、启用 / 禁用、任意位置插入，确认后写入向量库；文献元数据（标题 / 作者 / 摘要 / 关键词）由 LLM 自动提取，可人工修正

### 混合检索与引用问答
- **查询改写**：本地 Ollama 模型对问题做指代消解与关键信息补全，**同时输出中英双语查询**（英文文献库用中文提问也能命中）
- **双路召回**：BM25 关键词检索（jieba 分词 + 内存索引）与向量检索（text-embedding-3-large）并行执行，每路独立降级
- **RRF 融合 + 交叉编码器重排**：多路结果按 Reciprocal Rank Fusion 合并去重，再由 qwen3-reranker 精排
- **级联短路**：当 RRF 粗排第一名同时是双路各自的第一名（强共识）时跳过重排，约 17% 查询免去 CPU 推理，评测验证精度零回退
- **引用溯源**：回答强制携带 `[n]` 引用标注，SSE 流式输出（`sources → delta* → done`），引用持久化并支持点击跳转

### 语义缓存
- **exact 级**（O(1)）：同一问题重复提问直接命中，端到端延迟从约 20s 降至约 100ms（-99%）
- **semantic 级**：近似问题经向量检索命中缓存答案，约 1-4s；文献重建 / 删除时按检索范围自动失效

### 评测与可观测
- **检索质量评测**：golden 数据集跑 Recall@K / MRR / Precision@K，叠加 LLM-as-judge 的忠实度 / 相关性评分，支持配置 A/B 对比（如关闭重排、关闭双语），结果落库可追溯调参历史
- **链路诊断**：每次问答的检索明细（改写前后查询、各路命中、重排分数、各阶段耗时、缓存命中等级）写入 `rag_retrieval_log`，配合 Prometheus 指标定位检索问题

## 检索质量评测数据

以下数据基于内置样例数据集（18 个问题，针对交通拥堵预测文献，`rag-eval/golden-set.json`），评测接口与数据集均可替换：

| 配置 | Recall@6 | MRR | 说明 |
|------|----------|-----|------|
| 纯向量（改造前基线） | 0.722 | 0.551 | 单路检索，无改写 / BM25 / 重排 |
| 双语混合检索（当前默认） | **0.944** | **0.747** | 双语改写 + BM25/向量双路 + RRF + 重排 |
| 关闭双语改写 | 0.889 | 0.731 | 英文改写路对中文文献召回有增益 |
| 级联短路开启 | 0.889 | 0.778 | 与全量重排零回退，17% 查询免重排，延迟 -11% |

语义缓存端到端延迟（同一问题连问）：冷启动全链路约 16.6s → exact 命中约 147ms → semantic 命中约 1-4s。

## 架构

```
┌──────────────┐   SSE (sources→delta→done)   ┌──────────────────────────────┐
│ Vue 3 前端    │ ───────────────────────────▶ │ ChatStreamService             │
└──────────────┘                              │  ├─ 语义缓存查询 (exact→semantic)│
                                              │  ├─ 查询改写 (Ollama, 中英双语) │
                                              │  └─ RagRetrievalService         │
                                              │     ├─ BM25 (jieba 内存索引)    │
                                              │     ├─ 向量检索 (Chroma)        │
                                              │     ├─ RRF 融合 (k=60)          │
                                              │     └─ 重排 (llama-server)      │
                                              └──────────────┬───────────────┘
                                                     MySQL │ Redis │ Chroma │ Ollama │ llama-server
```

## 技术栈

| 技术 | 版本 | 用途 |
|------|------|------|
| Spring Boot | 3.5.13 | 基础框架 |
| Spring AI | 1.1.4 | LLM / 向量抽象 |
| Spring Security + jjwt | 6.5 / 0.12.6 | JWT 双 Token 认证 |
| MyBatis | 3.0.4 | ORM |
| MySQL | 8.x | 业务数据 |
| Redis | 7.x | 语义缓存、Redisson 分布式锁 |
| Chroma | 1.x | 向量库（经 Spring AI 抽象，可替换） |
| OpenDataLoader | 2.5.0 | PDF 结构化解析 |
| Vue 3 + Vite + naive-ui | - | 前端界面 |

## 快速开始

### 1. 前置依赖

| 服务 | 默认地址 | 用途 |
|------|---------|------|
| MySQL | localhost:3306 | 业务数据 |
| Redis | localhost:6379 | 语义缓存、分布式锁 |
| Chroma | localhost:8000 | 向量库（`pip install chromadb && chroma run`） |
| Ollama | localhost:11434 | 查询改写（`ollama pull qwen2.5-instruct:latest`） |
| llama-server | 127.0.0.1:8081 | 重排（可选，未启动时自动降级为按融合分数排序） |

重排服务需 llama.cpp 的 `llama-server`（Ollama 无 rerank 端点）。模型复用 Ollama 已下载的 qwen3-reranker GGUF（`ollama pull qwen3-reranker`，blob 路径可用 `ollama show qwen3-reranker` 查询）：

```bash
llama-server.exe -m <qwen3-reranker-gguf路径> --reranking --pooling rank \
  --host 127.0.0.1 --port 8081 --ctx-size 8192 --ubatch-size 2048 --alias qwen3-reranker
```

> `--ubatch-size` 是物理 batch，默认 512 会导致输入超过 512 token 的请求返回 500，必须调大；`--ctx-size` 建议不超过 8192（llama-server 按 batch×ctx 预分配内存，16384+2048 会占用约 13GB）。

### 2. 初始化数据库

```bash
mysql -uroot -p < sql/init.sql
```

### 3. 配置环境变量

| 变量 | 说明 | 默认值 |
|------|------|--------|
| `DEEPSEEK_API_KEY` | 聊天模型 Key（DeepSeek 官方 API） | 无（必填） |
| `OPENAI_API_KEY` | embedding Key（OpenAI 兼容代理） | 无（必填） |
| `OPENAI_BASE_URL` | embedding 服务地址 | `https://xiaoai.plus` |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | 数据库连接 | `localhost:3306/ragadb` / root / 123456 |
| `JWT_SECRET` | JWT 签名密钥（至少 32 字节） | 开发默认值（生产必改） |

> 聊天与 embedding 使用两套独立配置：DeepSeek 官方 API 无 embedding 接口，故 embedding 走 OpenAI 兼容代理。

### 4. 启动后端

```bash
cd RAG_Academic_Literature_Database
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

### 5. 启动前端

```bash
cd RAG_Academic_Literature_Database_Frontend
npm install
npm run dev                   # http://localhost:5173，/api 已代理到 8080
```

访问 http://localhost:5173 → 注册账号 → 新建知识库 → 上传 PDF → 核对切块并确认 → 开始带引用的问答。

## 配置参考

RAG 检索链路配置集中在 `application.yaml` 的 `app.rag.*`：

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `app.rag.enabled` | true | 总开关，关闭后问答走纯向量检索路径（A/B 对比用） |
| `app.rag.rewrite.dual-language` | true | 双语查询改写 |
| `app.rag.vector.top-k` / `threshold` | 15 / 0.2 | 向量召回数与相似度阈值（text-embedding-3-large 中文文献场景阈值需 ≤0.2） |
| `app.rag.fusion.k` / `top-k` | 60 / 10 | RRF 参数与融合候选数 |
| `app.rag.cascade.enabled` | true | 级联短路（RRF 强共识跳过重排） |
| `app.rag.rerank.top-n` | 6 | 重排输出数 |
| `app.rag.cache.similarity-threshold` | 0.75 | 语义缓存命中阈值 |
| `app.rag.eval.enabled` | true | 评测接口开关（仅 root 用户可调用） |

## 主要 API

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/api/auth/register` | 注册（自动创建默认知识库） |
| POST | `/api/auth/login` | 登录，返回双 Token |
| POST | `/api/auth/refresh` | 刷新 Token（轮换） |
| GET/POST | `/api/knowledge-bases` | 知识库列表 / 新建 |
| GET/POST | `/api/knowledge-bases/{kbId}/documents` | 文献列表 / 上传 |
| GET/PUT/DELETE | `/api/documents/{docId}` | 文献详情 / 元数据 / 删除 |
| GET | `/api/documents/{docId}/chunks` | 切块列表 |
| POST | `/api/documents/{docId}/index` | 确认切块并写入向量库 |
| POST | `/api/documents/{docId}/reparse` | 重新解析并重建索引 |
| POST | `/api/documents/{docId}/extract-metadata` | LLM 元数据提取 |
| GET/POST | `/api/conversations` | 会话列表 / 新建 |
| POST | `/api/chat/stream` | 流式问答（SSE） |
| POST | `/api/rag/eval/run` | 评测运行（root 用户，支持 A/B 配置对比） |
| GET | `/actuator/prometheus` | Prometheus 指标 |

## 项目结构

```
src/main/java/com/ai/ragadb/
├── controller/        # REST 接口
├── service/           # 业务服务（含 ChatStreamService 流式问答编排）
├── rag/               # RAG 检索链路
│   ├── config/        #   RagProperties / RagConfiguration（检索链路装配）
│   ├── service/       #   改写 / BM25 / 向量 / 重排 / 缓存 / 检索编排
│   └── eval/          #   评测服务（golden 数据集 + A/B 对比）
├── async/             # 异步任务（PDF 解析、切块、索引）
├── security/          # JWT 认证
├── domain/            # PO / DTO / VO
└── mapper/            # MyBatis
```

## License

[MIT](LICENSE)
