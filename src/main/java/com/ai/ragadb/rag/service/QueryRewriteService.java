package com.ai.ragadb.rag.service;

import org.springframework.ai.chat.messages.Message;

import java.util.List;

/**
 * 查询改写：用本地 qwen2.5-instruct 对用户问题做指代消解与关键信息补全，
 * 同时输出中文/英文两个语言的检索查询（跨语言知识库双路召回）。
 * 改写结果仅用于检索，不改变回答所用的问题原文。
 */
public interface QueryRewriteService {

    /**
     * 改写结果：zh/en 各为一个语言的检索查询；改写失败时主查询回退原始问题、副查询为 null。
     *
     * @param zh 中文查询（可为 null，表示中文侧不可用）
     * @param en 英文查询（可为 null，表示英文侧不可用）
     */
    record RewriteResult(String zh, String en) {

        /** 与原始问题同语言的查询（主查询，用于 rerank 与日志） */
        public String primary(boolean cjkQuestion) {
            return cjkQuestion ? zh : en;
        }

        /** 副语言查询（可为 null） */
        public String secondary(boolean cjkQuestion) {
            return cjkQuestion ? en : zh;
        }
    }

    /**
     * 改写用户问题（双语）。
     *
     * @param userId        用户 id（用于缓存隔离）
     * @param conversationId 会话 id（仅用于日志）
     * @param question      当前问题原文
     * @param history       最近对话历史（user/assistant 消息）
     * @return 双语改写结果；改写失败时主查询回退原始问题、副查询为 null
     */
    RewriteResult rewrite(Long userId, Long conversationId, String question, List<Message> history);
}
