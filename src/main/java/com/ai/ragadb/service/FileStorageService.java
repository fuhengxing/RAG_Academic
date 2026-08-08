package com.ai.ragadb.service;

import org.springframework.core.io.Resource;

import java.io.InputStream;
import java.nio.file.Path;

public interface FileStorageService {

    /**
     * 保存文件到 uploads/{userId}/{pdfId}{suffix}
     *
     * @return 保存后的完整路径
     */
    Path save(Long userId, String pdfId, String suffix, InputStream in);

    void delete(Path path);

    Resource load(Path path);
}
