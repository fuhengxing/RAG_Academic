package com.ai.ragadb.controller;

import com.ai.ragadb.domain.dto.ChunkCreateDTO;
import com.ai.ragadb.domain.dto.ChunkUpdateDTO;
import com.ai.ragadb.domain.dto.DocumentUpdateDTO;
import com.ai.ragadb.domain.query.DocumentQuery;
import com.ai.ragadb.domain.vo.DocumentStatusVO;
import com.ai.ragadb.domain.vo.DocumentVO;
import com.ai.ragadb.domain.vo.PageVO;
import com.ai.ragadb.domain.vo.Result;
import com.ai.ragadb.security.SecurityUtils;
import com.ai.ragadb.service.DocumentChunkService;
import com.ai.ragadb.service.DocumentService;
import com.ai.ragadb.service.MetadataExtractionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

@RestController
@RequestMapping
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentService documentService;
    private final DocumentChunkService documentChunkService;
    private final MetadataExtractionService metadataExtractionService;

    // ---------- 文献 ----------

    @GetMapping("/api/knowledge-bases/{kbId}/documents")
    public Result list(@PathVariable Long kbId, DocumentQuery query) {
        PageVO<DocumentVO> page = documentService.list(SecurityUtils.requireCurrentUserId(), kbId, query);
        return Result.ok(page);
    }

    @PostMapping("/api/knowledge-bases/{kbId}/documents")
    public Result upload(@PathVariable Long kbId,
                         @RequestParam("file") MultipartFile file) {
        DocumentVO vo = documentService.upload(SecurityUtils.requireCurrentUserId(), kbId, file);
        return Result.ok(vo);
    }

    @GetMapping("/api/documents/{docId}")
    public Result detail(@PathVariable Long docId) {
        return Result.ok(documentService.getDetail(SecurityUtils.requireCurrentUserId(), docId));
    }

    @PutMapping("/api/documents/{docId}")
    public Result update(@PathVariable Long docId, @Valid @RequestBody DocumentUpdateDTO dto) {
        documentService.updateMetadata(SecurityUtils.requireCurrentUserId(), docId, dto);
        return Result.ok();
    }

    @DeleteMapping("/api/documents/{docId}")
    public Result delete(@PathVariable Long docId) {
        documentService.delete(SecurityUtils.requireCurrentUserId(), docId);
        return Result.ok();
    }

    @GetMapping("/api/documents/{docId}/file")
    public ResponseEntity<Resource> file(@PathVariable Long docId) {
        Resource resource = documentService.getFile(SecurityUtils.requireCurrentUserId(), docId);
        if (!resource.exists()) {
            return ResponseEntity.notFound().build();
        }
        String filename = URLEncoder.encode(Objects.requireNonNull(resource.getFilename()), StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header("Content-Disposition", "inline; filename=\"" + filename + "\"")
                .body(resource);
    }

    @GetMapping("/api/documents/{docId}/status")
    public Result status(@PathVariable Long docId) {
        DocumentStatusVO vo = documentService.getStatus(SecurityUtils.requireCurrentUserId(), docId);
        return Result.ok(vo);
    }

    @PostMapping("/api/documents/{docId}/index")
    public Result index(@PathVariable Long docId) {
        documentService.index(SecurityUtils.requireCurrentUserId(), docId);
        return Result.ok();
    }

    @PostMapping("/api/documents/{docId}/reindex")
    public Result reindex(@PathVariable Long docId) {
        documentService.reindex(SecurityUtils.requireCurrentUserId(), docId);
        return Result.ok();
    }

    @PostMapping("/api/documents/{docId}/reparse")
    public Result reparse(@PathVariable Long docId) {
        documentService.reparse(SecurityUtils.requireCurrentUserId(), docId);
        return Result.ok();
    }

    @PostMapping("/api/documents/{docId}/extract-metadata")
    public Result extractMetadata(@PathVariable Long docId) {
        DocumentVO vo = metadataExtractionService.extract(SecurityUtils.requireCurrentUserId(), docId);
        return Result.ok(vo);
    }

    // ---------- 切块 ----------

    @GetMapping("/api/documents/{docId}/chunks")
    public Result chunks(@PathVariable Long docId) {
        return Result.ok(documentService.listChunks(SecurityUtils.requireCurrentUserId(), docId));
    }

    @GetMapping("/api/documents/{docId}/content")
    public Result content(@PathVariable Long docId) {
        return Result.ok(documentService.getContent(SecurityUtils.requireCurrentUserId(), docId));
    }

    @PostMapping("/api/documents/{docId}/chunks/insert")
    public Result insertChunk(@PathVariable Long docId, @Valid @RequestBody ChunkCreateDTO dto) {
        documentChunkService.addChunk(SecurityUtils.requireCurrentUserId(), docId, dto);
        return Result.ok();
    }

    @PutMapping("/api/documents/chunks/{chunkId}")
    public Result updateChunk(@PathVariable Long chunkId, @Valid @RequestBody ChunkUpdateDTO dto) {
        documentChunkService.updateChunk(SecurityUtils.requireCurrentUserId(), chunkId, dto);
        return Result.ok();
    }

    @DeleteMapping("/api/documents/chunks/{chunkId}")
    public Result deleteChunk(@PathVariable Long chunkId) {
        documentChunkService.deleteChunk(SecurityUtils.requireCurrentUserId(), chunkId);
        return Result.ok();
    }
}
