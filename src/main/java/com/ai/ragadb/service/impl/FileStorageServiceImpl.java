package com.ai.ragadb.service.impl;

import com.ai.ragadb.service.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Slf4j
@Service
public class FileStorageServiceImpl implements FileStorageService {

    @Value("${file.upload-dir}")
    private String uploadDir;

    @Override
    public Path save(Long userId, String pdfId, String suffix, InputStream in) {
        try {
            Path userDir = Paths.get(uploadDir, String.valueOf(userId));
            Files.createDirectories(userDir);
            Path target = userDir.resolve(pdfId + suffix);
            Files.copy(in, target);
            return target;
        } catch (IOException e) {
            throw new RuntimeException("文件保存失败", e);
        }
    }

    @Override
    public void delete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("删除文件失败: {}", path, e);
        }
    }

    @Override
    public Resource load(Path path) {
        return new FileSystemResource(path);
    }
}
