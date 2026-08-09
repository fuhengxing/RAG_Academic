# RAG_Academic - Enterprise PDF Literature RAG Knowledge Base

This project is a RAG knowledge base platform built for academic literature reading: upload a PDF, and the system automatically performs structured parsing, semantic chunking, and vector indexing, then answers questions with numbered citations `[n]` that jump to the exact page in the source PDF.

Backend: **Spring Boot 3.5 + Spring AI 1.1.4** · Frontend: **Vue 3 + naive-ui** academic-styled UI (separate repository, see *Quick Start*).

## Features

### Document Pipeline
- **Structured parsing**: OpenDataLoader 2.5 extracts PDFs in reading order (XY-Cut), recognizing headings / lists / tables and filtering headers & footers, outputting per-page Markdown; automatic fallback to PDFBox plain-text extraction on failure
- **Section-aware chunking**: heading hierarchy is preserved as section paths (e.g. `3 Experiment Design > 3.2 Data Source`) carried by both chunks and retrieval results; numbered headings (`2.1 Model Structure`) get dedicated fallback detection, and formula-like false headings are filtered out
- **Paragraph-atomic chunking**: paragraphs never split across chunks, with sentence-level overlap (1-2 sentences) between neighboring chunks to avoid semantic breaks; oversized tables are kept atomic with their headers
- **Manual review**: chunks can be edited, enabled / disabled, or inserted at any position before being confirmed into the vector store; document metadata (title / author / abstract / keywords) is auto-extracted by LLM and manually correctable

### Hybrid Retrieval & Citation Q&A
- **Query rewriting**: a local Ollama model performs coreference resolution and key-information completion on the question, **outputting both Chinese and English queries** (Chinese questions hit English literature too)
- **Dual-path recall**: BM25 keyword retrieval (jieba tokenization + in-memory index) and vector retrieval (text-embedding-3-large) run in parallel, each degrading independently
- **RRF fusion + cross-encoder reranking**: multi-path results merged and deduplicated via Reciprocal Rank Fusion, then re-ranked by qwen3-reranker
- **Cascade skip**: when the RRF top-1 is also the top-1 of both retrieval paths (strong consensus), reranking is skipped — ~17% of queries avoid CPU inference with zero measured quality regression
- **Citation tracing**: answers carry forced `[n]` citation markers, streamed via SSE (`sources → delta* → done`), citations persisted and clickable to jump pages

### Semantic Cache
- **exact level** (O(1)): repeated identical questions hit directly, end-to-end latency drops from ~20s to ~100ms (-99%)
- **semantic level**: near-duplicate questions hit cached answers via vector lookup in ~1-4s; automatically invalidated by retrieval scope on document rebuild / delete

### Evaluation & Observability
- **Retrieval quality evaluation**: golden dataset measures Recall@K / MRR / Precision@K, plus LLM-as-judge faithfulness / relevance scores, with config A/B comparison (e.g. rerank off, bilingual off); results persisted for tuning-history traceability
- **Per-query diagnostics**: retrieval details of every Q&A (pre/post-rewrite queries, per-path hits, rerank scores, per-phase latency, cache hit level) are written to `rag_retrieval_log`, with Prometheus metrics for locating retrieval issues

## Architecture

```
┌──────────────┐   SSE (sources→delta→done)   ┌──────────────────────────────┐
│ Vue 3 frontend │ ─────────────────────────▶ │ ChatStreamService             │
└──────────────┘                              │  ├─ cache lookup (exact→semantic)│
                                              │  ├─ query rewrite (Ollama, bi-lingual) │
                                              │  └─ RagRetrievalService         │
                                              │     ├─ BM25 (jieba in-memory)   │
                                              │     ├─ vector search (Chroma)   │
                                              │     ├─ RRF fusion (k=60)        │
                                              │     └─ rerank (llama-server)    │
                                              └──────────────┬───────────────┘
                                                     MySQL │ Redis │ Chroma │ Ollama │ llama-server
```

## Tech Stack

| Technology | Version | Purpose |
|------------|---------|---------|
| Spring Boot | 3.5.13 | Framework |
| Spring AI | 1.1.4 | LLM / vector abstractions |
| Spring Security + jjwt | 6.5 / 0.12.6 | JWT dual-token auth |
| MyBatis | 3.0.4 | ORM |
| MySQL | 8.x | Business data |
| Redis | 7.x | Semantic cache, Redisson distributed locks |
| Chroma | 1.x | Vector store (via Spring AI abstraction, swappable) |
| OpenDataLoader | 2.5.0 | Structured PDF parsing |
| Vue 3 + Vite + naive-ui | - | Frontend |

## Quick Start

### 1. Dependencies

| Service | Default | Purpose |
|---------|---------|---------|
| MySQL | localhost:3306 | Business data |
| Redis | localhost:6379 | Cache & locks |
| Chroma | localhost:8000 | Vector store (`pip install chromadb && chroma run`) |
| Ollama | localhost:11434 | Query rewrite (`ollama pull qwen2.5-instruct:latest`) |
| llama-server | 127.0.0.1:8081 | Rerank (optional; auto-degrades to rank-by-fusion-score if down) |

Reranking requires llama.cpp's `llama-server` (Ollama has no rerank endpoint). Reuse the qwen3-reranker GGUF downloaded by Ollama (locate it with `ollama show qwen3-reranker`):

```bash
llama-server.exe -m <path-to-qwen3-reranker-gguf> --reranking --pooling rank \
  --host 127.0.0.1 --port 8081 --ctx-size 8192 --ubatch-size 2048 --alias qwen3-reranker
```

> `--ubatch-size` is the physical batch size (default 512) — requests whose input exceeds 512 tokens will 500. Keep it ≥2048. Keep `--ctx-size` ≤8192: llama-server pre-allocates memory proportional to batch×ctx (16384+2048 uses ~13GB).

### 2. Database

```bash
mysql -uroot -p < sql/init.sql
```

### 3. Environment Variables

| Variable | Description | Default |
|----------|-------------|---------|
| `DEEPSEEK_API_KEY` | Chat model key (DeepSeek official API) | required |
| `OPENAI_API_KEY` | Embedding key (OpenAI-compatible proxy) | required |
| `OPENAI_BASE_URL` | Embedding endpoint | required |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | Database | `localhost:3306/ragadb` / root / 123456 |
| `JWT_SECRET` | JWT signing secret (≥32 bytes) | dev default (change in prod) |

Chat and embedding use separate providers: DeepSeek's official API does not offer an embedding endpoint, so embeddings go through an OpenAI-compatible proxy.

### 4. Backend

```bash
cd RAG_Academic
./mvnw spring-boot:run
```

### 5. Frontend

```bash
cd RAG_Academic_Literature_Database_Frontend
npm install
npm run dev        # http://localhost:5173, /api proxied to 8080
```

Open http://localhost:5173 → register → create a knowledge base → upload a PDF → review chunks → ask questions with clickable citations.

## Configuration Reference

Retrieval-chain settings live under `app.rag.*` in `application.yaml`:

| Setting | Default | Description |
|---------|---------|-------------|
| `app.rag.enabled` | true | Master switch; when off, Q&A uses plain vector retrieval (for A/B) |
| `app.rag.rewrite.dual-language` | true | Bilingual query rewriting |
| `app.rag.vector.top-k` / `threshold` | 15 / 0.2 | Vector recall count and similarity threshold (text-embedding-3-large needs ≤0.2 for Chinese literature) |
| `app.rag.fusion.k` / `top-k` | 60 / 10 | RRF parameters and fused candidate count |
| `app.rag.cascade.enabled` | true | Cascade skip (RRF strong consensus skips rerank) |
| `app.rag.rerank.top-n` | 6 | Rerank output count |
| `app.rag.cache.similarity-threshold` | 0.75 | Semantic cache hit threshold |
| `app.rag.eval.enabled` | true | Eval endpoint switch (root user only) |

## Main APIs

| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/auth/register` | Register (auto-creates default KB) |
| POST | `/api/auth/login` | Login, returns dual tokens |
| POST | `/api/auth/refresh` | Refresh token (rotation) |
| GET/POST | `/api/knowledge-bases` | List / create knowledge bases |
| GET/POST | `/api/knowledge-bases/{kbId}/documents` | List / upload documents |
| GET/PUT/DELETE | `/api/documents/{docId}` | Document detail / metadata / delete |
| GET | `/api/documents/{docId}/chunks` | Chunk list |
| POST | `/api/documents/{docId}/index` | Confirm chunks and write to vector store |
| POST | `/api/documents/{docId}/reparse` | Re-parse and rebuild index |
| POST | `/api/documents/{docId}/extract-metadata` | LLM metadata extraction |
| GET/POST | `/api/conversations` | List / create conversations |
| POST | `/api/chat/stream` | Streaming Q&A (SSE) |
| POST | `/api/rag/eval/run` | Run evaluation (root user, A/B configs) |
| GET | `/actuator/prometheus` | Prometheus metrics |

## Project Structure

```
src/main/java/com/ai/ragadb/
├── controller/        # REST endpoints
├── service/           # Business services (incl. ChatStreamService streaming orchestration)
├── rag/               # RAG retrieval chain
│   ├── config/        #   RagProperties / RagConfiguration (retrieval wiring)
│   ├── service/       #   rewrite / BM25 / vector / rerank / cache / retrieval orchestration
│   └── eval/          #   evaluation (golden dataset + A/B)
├── async/             # Async tasks (PDF parsing, chunking, indexing)
├── security/          # JWT auth
├── domain/            # PO / DTO / VO
└── mapper/            # MyBatis
```

## License

[MIT](LICENSE)
