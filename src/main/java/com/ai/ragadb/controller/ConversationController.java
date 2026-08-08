package com.ai.ragadb.controller;

import com.ai.ragadb.domain.dto.ConversationCreateDTO;
import com.ai.ragadb.domain.vo.Result;
import com.ai.ragadb.security.SecurityUtils;
import com.ai.ragadb.service.ConversationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/conversations")
@RequiredArgsConstructor
public class ConversationController {

    private final ConversationService conversationService;

    /** 会话列表：?kbId= 或 ?documentId=（二选一） */
    @GetMapping
    public Result list(@RequestParam(required = false) Long kbId,
                       @RequestParam(required = false) Long documentId) {
        return Result.ok(conversationService.list(SecurityUtils.requireCurrentUserId(), kbId, documentId));
    }

    @PostMapping
    public Result create(@Valid @RequestBody ConversationCreateDTO dto) {
        return Result.ok(conversationService.create(SecurityUtils.requireCurrentUserId(), dto));
    }

    @PutMapping("/{id}")
    public Result rename(@PathVariable Long id, @Valid @RequestBody RenameDTO dto) {
        conversationService.rename(SecurityUtils.requireCurrentUserId(), id, dto.getTitle());
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result delete(@PathVariable Long id) {
        conversationService.delete(SecurityUtils.requireCurrentUserId(), id);
        return Result.ok();
    }

    @GetMapping("/{id}/messages")
    public Result messages(@PathVariable Long id) {
        return Result.ok(conversationService.messages(SecurityUtils.requireCurrentUserId(), id));
    }

    @Data
    public static class RenameDTO {

        @NotBlank(message = "标题不能为空")
        @Size(max = 200, message = "标题长度不能超过200")
        private String title;
    }
}
