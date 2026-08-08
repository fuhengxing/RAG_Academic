package com.ai.ragadb.controller;

import com.ai.ragadb.domain.vo.Result;
import com.ai.ragadb.rag.config.RagProperties;
import com.ai.ragadb.rag.eval.RagEvalModel.EvalReport;
import com.ai.ragadb.rag.eval.RagEvalModel.EvalRequest;
import com.ai.ragadb.rag.eval.RagEvalService;
import com.ai.ragadb.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * RAG 评测（开发/评测工具）：golden 数据集跑检索与答案指标，支持 A/B 配置对比。
 * 仅 root 用户可用，app.rag.eval.enabled=false 时整体关停。
 */
@RestController
@RequestMapping("/api/rag/eval")
@RequiredArgsConstructor
public class RagEvalController {

    private final RagEvalService ragEvalService;
    private final RagProperties ragProperties;

    @PostMapping("/run")
    public Result run(@RequestBody EvalRequest request) {
        Long userId = SecurityUtils.requireCurrentUserId();
        if (!ragProperties.getEval().isEnabled()) {
            throw new RuntimeException("评测功能已关闭");
        }
        if (!userId.equals(3L)) {
            throw new RuntimeException("仅 root 用户可执行评测");
        }
        return Result.ok(ragEvalService.run(userId, request));
    }
}
