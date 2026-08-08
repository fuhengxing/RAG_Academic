package com.ai.ragadb.controller;

import com.ai.ragadb.domain.dto.KnowledgeBaseCreateDTO;
import com.ai.ragadb.domain.dto.KnowledgeBaseUpdateDTO;
import com.ai.ragadb.domain.vo.KnowledgeBaseVO;
import com.ai.ragadb.domain.vo.Result;
import com.ai.ragadb.security.SecurityUtils;
import com.ai.ragadb.service.KnowledgeBaseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/knowledge-bases")
@RequiredArgsConstructor
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;

    @GetMapping
    public Result list() {
        List<KnowledgeBaseVO> list = knowledgeBaseService.list(SecurityUtils.requireCurrentUserId());
        return Result.ok(list);
    }

    @PostMapping
    public Result create(@Valid @RequestBody KnowledgeBaseCreateDTO dto) {
        return Result.ok(knowledgeBaseService.create(SecurityUtils.requireCurrentUserId(), dto));
    }

    @GetMapping("/{id}")
    public Result get(@PathVariable Long id) {
        return Result.ok(knowledgeBaseService.get(SecurityUtils.requireCurrentUserId(), id));
    }

    @PutMapping("/{id}")
    public Result update(@PathVariable Long id, @Valid @RequestBody KnowledgeBaseUpdateDTO dto) {
        knowledgeBaseService.update(SecurityUtils.requireCurrentUserId(), id, dto);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result delete(@PathVariable Long id) {
        knowledgeBaseService.delete(SecurityUtils.requireCurrentUserId(), id);
        return Result.ok();
    }
}
