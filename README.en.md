# RAG_Academic_Literature_Database - Enterprise PDF Literature RAG Knowledge Base

This project is a RAG knowledge base platform built for academic literature reading: upload a PDF, and the system automatically performs structured parsing, semantic chunking, and vector indexing, then answers questions with numbered citations `[n]` that jump to the exact page in the source PDF.

Backend: **Spring Boot 3.5 + Spring AI 1.1.4** · Frontend: **Vue 3 + naive-ui** (separate repository).

## Highlights

- **Document pipeline**: OpenDataLoader structured PDF parsing (XY-Cut reading order, heading/list/table recognition, header/footer removal) with automatic PDFBox fallback; Markdown output per page; section-aware chunking that preserves heading hierarchy as `section_path`; paragraph-atomic chunking with sentence-level overlap; manual chunk review (edit / disable / insert) before vector indexing
- **Hybrid retrieval**: bilingual query rewriting (Chinese + English via local Ollama model) → parallel BM25 (jieba tokenizer, in-memory index) and vector retrieval (text-embedding-3-large) → RRF fusion (k=60) → cross-encoder reranking (qwen3-reranker)
- **Cascade skip**: when the RRF top-1 is the top-1 of both retrieval paths (strong consensus), reranking is skipped — ~17% of queries bypass CPU inference with zero measured quality regression
- **Semantic cache**: exact-match answers served in ~100ms (-99% end-to-end latency); near-duplicate questions served via vector lookup in 1-4s; automatically invalidated on document rebuild/delete
- **Citation-grounded Q&A**: streaming SSE (`sources → delta* → done`), forced `[n]` citation markers, citations persisted and clickable
- **Evaluation & observability**: golden-set evaluation (Recall@K / MRR / Precision@K + LLM-as-judge faithfulness/relevance) with config A/B comparison; per-query retrieval diagnostics in `rag_retrieval_log` plus Prometheus metrics

## Retrieval Quality (sample golden set, 18 questions)

| Config | Recall@6 | MRR |
|--------|----------|-----|
| Vector-only (pre-hybrid baseline) | 0.722 | 0.551 |
| Bilingual hybrid retrieval (default) | **0.944** | **0.747** |
| Bilingual off | 0.889 | 0.731 |
| Cascade skip on | 0.889 | 0.778 (zero regression vs full rerank, -11% latency) |

Semantic cache latency for repeated questions: cold full-chain ~16.6s → exact hit ~147ms → semantic hit 1-4s.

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
| `OPENAI_BASE_URL` | Embedding endpoint | `https://xiaoai.plus` |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | Database | `localhost:3306/ragadb` / root / 123456 |
| `JWT_SECRET` | JWT signing secret (≥32 bytes) | dev default (change in prod) |

Chat and embedding use separate providers: DeepSeek's official API does not offer an embedding endpoint, so embeddings go through an OpenAI-compatible proxy.

### 4. Backend

```bash
cd RAG_Academic_Literature_Database
./mvnw spring-boot:run
```

### 5. Frontend

```bash
cd RAG_Academic_Literature_Database_Frontend
npm install
npm run dev        # http://localhost:5173, /api proxied to 8080
```

Open http://localhost:5173 → register → create a knowledge base → upload a PDF → review chunks → ask questions with clickable citations.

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

## License

[MIT](LICENSE)
