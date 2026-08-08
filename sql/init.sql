-- ============================================================
-- RAG_Academic_Literature_Database 文献RAG知识库 初始化脚本 (MySQL 8.x, InnoDB, utf8mb4)
-- 用法: mysql -uroot -p < sql/init.sql
-- ============================================================
CREATE DATABASE IF NOT EXISTS ragadb DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE ragadb;

-- 1. 用户表
CREATE TABLE IF NOT EXISTS app_user (
  id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  username      VARCHAR(50)  NOT NULL COMMENT '登录名',
  password      VARCHAR(100) NOT NULL COMMENT 'BCrypt哈希',
  nickname      VARCHAR(50)  DEFAULT NULL COMMENT '昵称',
  email         VARCHAR(100) DEFAULT NULL COMMENT '邮箱',
  avatar        VARCHAR(255) DEFAULT NULL COMMENT '头像URL',
  created_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_app_user_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- 2. 知识库表
CREATE TABLE IF NOT EXISTS knowledge_base (
  id            BIGINT        NOT NULL AUTO_INCREMENT,
  user_id       BIGINT        NOT NULL COMMENT '所属用户',
  name          VARCHAR(100)  NOT NULL COMMENT '知识库名称',
  description   VARCHAR(500)  DEFAULT NULL,
  created_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_kb_user (user_id),
  KEY idx_kb_user_created (user_id, created_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库表';

-- 3. 文献文档表
CREATE TABLE IF NOT EXISTS document (
  id               BIGINT        NOT NULL AUTO_INCREMENT,
  user_id          BIGINT        NOT NULL COMMENT '所属用户',
  knowledge_base_id BIGINT       NOT NULL COMMENT '所属知识库',
  pdf_id           VARCHAR(64)   NOT NULL COMMENT 'PDF UUID：文件名 + 向量docId前缀',
  original_name    VARCHAR(255)  NOT NULL COMMENT '原始文件名',
  storage_path     VARCHAR(500)  NOT NULL COMMENT 'uploads/{userId}/{pdfId}.pdf',
  md_path          VARCHAR(500)  DEFAULT NULL COMMENT 'OpenDataLoader生成的Markdown文件路径 uploads/{userId}/{pdfId}.md',
  status           VARCHAR(32)   NOT NULL DEFAULT 'PROCESSING' COMMENT 'PROCESSING/REVIEW_REQUIRED/INDEXING/READY/FAILED',
  chunk_count      INT           NOT NULL DEFAULT 0,
  error_message    VARCHAR(1000) DEFAULT NULL,
  title            VARCHAR(500)  DEFAULT NULL COMMENT 'LLM抽取标题',
  authors          TEXT COMMENT 'JSON数组字符串，如 ["A","B"]',
  abstract_content TEXT COMMENT '摘要',
  keywords         TEXT COMMENT 'JSON数组字符串',
  journal          VARCHAR(255)  DEFAULT NULL,
  publication_year INT           DEFAULT NULL,
  tags             VARCHAR(255)  DEFAULT NULL COMMENT '逗号分隔用户标签',
  metadata_source  VARCHAR(16)   DEFAULT NULL COMMENT 'LLM/FILENAME/MANUAL',
  indexed_time     DATETIME      DEFAULT NULL,
  created_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_doc_pdf_id (pdf_id),
  KEY idx_doc_user_kb (user_id, knowledge_base_id),
  KEY idx_doc_user_kb_created (user_id, knowledge_base_id, created_time),
  KEY idx_doc_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文献文档表';

-- 4. 文档切块表
CREATE TABLE IF NOT EXISTS document_chunk (
  id                BIGINT       NOT NULL AUTO_INCREMENT,
  user_id           BIGINT       NOT NULL,
  knowledge_base_id BIGINT       NOT NULL,
  document_id       BIGINT       NOT NULL,
  chunk_index       INT          NOT NULL COMMENT '切块序号',
  page_number       INT          DEFAULT NULL COMMENT '来源页码',
  section_path      VARCHAR(500) DEFAULT NULL COMMENT '切块所属章节路径（从markdown标题层级生成）',
  original_content  MEDIUMTEXT,
  content           MEDIUMTEXT,
  metadata_json     TEXT COMMENT '可编辑的切块元数据JSON（备注/标签等）',
  enabled           TINYINT(1)   NOT NULL DEFAULT 1,
  status            VARCHAR(32)  NOT NULL DEFAULT 'PENDING_REVIEW' COMMENT 'PENDING_REVIEW/EDITED/DISABLED/INDEXED',
  vector_doc_id     VARCHAR(128) DEFAULT NULL COMMENT '向量库文档id = {pdf_id}_{chunkId}',
  created_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_chunk_doc_index (document_id, chunk_index),
  KEY idx_chunk_user_kb (user_id, knowledge_base_id),
  KEY idx_chunk_status (status),
  KEY idx_chunk_vector_doc (vector_doc_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档切块表';

-- 5. 会话表（KB范围 与 单文档范围 互斥）
CREATE TABLE IF NOT EXISTS conversation (
  id                BIGINT       NOT NULL AUTO_INCREMENT,
  user_id           BIGINT       NOT NULL,
  knowledge_base_id BIGINT       DEFAULT NULL COMMENT 'KB范围会话',
  document_id       BIGINT       DEFAULT NULL COMMENT '单文档范围会话',
  title             VARCHAR(200) NOT NULL,
  created_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_conv_user_updated (user_id, updated_time),
  KEY idx_conv_kb (knowledge_base_id),
  KEY idx_conv_doc (document_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会话表';

-- 6. 消息表
CREATE TABLE IF NOT EXISTS message (
  id              BIGINT       NOT NULL AUTO_INCREMENT,
  user_id         BIGINT       NOT NULL,
  conversation_id BIGINT       NOT NULL,
  role            VARCHAR(16)  NOT NULL COMMENT 'user/assistant',
  content         MEDIUMTEXT,
  sources_json    TEXT COMMENT '本条回复的引用来源JSON数组',
  created_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_msg_conv (conversation_id, id),
  KEY idx_msg_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='消息表';

-- 7. 消息引用来源表
CREATE TABLE IF NOT EXISTS message_citation (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  user_id        BIGINT       NOT NULL,
  message_id     BIGINT       NOT NULL,
  document_id    BIGINT       DEFAULT NULL,
  chunk_id       BIGINT       DEFAULT NULL,
  citation_index INT          NOT NULL COMMENT '答案中的[n]编号',
  document_name  VARCHAR(255) DEFAULT NULL,
  page_number    INT          DEFAULT NULL,
  section_path   VARCHAR(500) DEFAULT NULL COMMENT '引用来源章节路径',
  snippet        TEXT,
  created_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_cit_message (message_id),
  KEY idx_cit_document (document_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='消息引用来源表';

-- 8. 刷新令牌表（refresh token 轮换 + 吊销）
CREATE TABLE IF NOT EXISTS refresh_token (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  user_id      BIGINT       NOT NULL,
  token_id     VARCHAR(64)  NOT NULL COMMENT 'JWT jti',
  token_hash   CHAR(64)     NOT NULL COMMENT 'SHA-256(refreshToken字符串)',
  expires_at   DATETIME     NOT NULL,
  revoked      TINYINT(1)   NOT NULL DEFAULT 0,
  replaced_by  VARCHAR(64)  DEFAULT NULL COMMENT '轮换后的新jti',
  created_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_rt_hash (token_hash),
  UNIQUE KEY uk_rt_jti (token_id),
  KEY idx_rt_user (user_id),
  KEY idx_rt_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='刷新令牌表';

-- 9. RAG 检索诊断日志表（每次检索一条，可观测性）
CREATE TABLE IF NOT EXISTS rag_retrieval_log (
  id                   BIGINT        NOT NULL AUTO_INCREMENT,
  user_id              BIGINT        NOT NULL,
  conversation_id      BIGINT        NOT NULL,
  user_message_id      BIGINT        DEFAULT NULL COMMENT '用户消息id',
  assistant_message_id BIGINT        DEFAULT NULL COMMENT '助手消息id',
  question             VARCHAR(2000) DEFAULT NULL COMMENT '原始问题',
  search_query         VARCHAR(2000) DEFAULT NULL COMMENT '改写后的检索查询',
  mode                 VARCHAR(100)  DEFAULT NULL COMMENT '检索链路mode串（rewrite+bm25+vector+rrf-rerank）',
  bm25_hits            INT           DEFAULT NULL COMMENT 'BM25 路命中数',
  vector_hits          INT           DEFAULT NULL COMMENT '向量路命中数',
  rrf_hits             INT           DEFAULT NULL COMMENT 'RRF 融合后候选数',
  rerank_scores_json   TEXT          DEFAULT NULL COMMENT '重排分数JSON [{"chunkId":910,"score":0.99}]',
  final_chunks_json    TEXT          DEFAULT NULL COMMENT '最终候选 chunkId 列表 JSON',
  bm25_ms              INT           DEFAULT NULL,
  vector_ms            INT           DEFAULT NULL,
  rerank_ms            INT           DEFAULT NULL,
  total_ms             INT           DEFAULT NULL,
  rrf_top1_score       DECIMAL(8,6)  DEFAULT NULL COMMENT 'RRF融合top1分数（级联短路判定依据）',
  cascade_skipped      TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '级联短路跳过重排',
  ttft_ms              INT           DEFAULT NULL COMMENT '首条delta延迟(ms)',
  cache_hit            TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '语义缓存命中（0=未命中，1=exact，2=semantic）',
  created_time         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_rrl_conv (conversation_id, id),
  KEY idx_rrl_user_created (user_id, created_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='RAG检索诊断日志表';

-- 10. RAG 评测运行记录表（golden 数据集评测，支持 A/B 历史对比）
CREATE TABLE IF NOT EXISTS rag_eval_run (
  id               BIGINT        NOT NULL AUTO_INCREMENT,
  dataset_name     VARCHAR(100)  NOT NULL COMMENT 'golden 数据集名',
  config_key       VARCHAR(100)  NOT NULL COMMENT '配置组合标识（如 full/rerank-off）',
  question_count   INT           NOT NULL,
  recall_at_k      DECIMAL(6,4)  DEFAULT NULL COMMENT 'Recall@K（K=app.rag.eval.recall-k）',
  mrr              DECIMAL(6,4)  DEFAULT NULL,
  precision_at_k   DECIMAL(6,4)  DEFAULT NULL,
  avg_faithfulness DECIMAL(6,4)  DEFAULT NULL COMMENT '忠实度均分(1-5)',
  avg_relevance    DECIMAL(6,4)  DEFAULT NULL COMMENT '相关性均分(1-5)',
  total_latency_ms BIGINT        DEFAULT NULL,
  detail_json      MEDIUMTEXT    DEFAULT NULL COMMENT '每例明细 JSON（命中chunk/分数/诊断）',
  created_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_er_dataset_time (dataset_name, created_time),
  KEY idx_er_config (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='RAG评测运行记录表';
