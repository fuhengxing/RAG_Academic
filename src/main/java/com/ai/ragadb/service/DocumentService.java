package com.ai.ragadb.service;

import com.ai.ragadb.domain.dto.DocumentUpdateDTO;
import com.ai.ragadb.domain.query.DocumentQuery;
import com.ai.ragadb.domain.vo.ChunkVO;
import com.ai.ragadb.domain.vo.DocumentStatusVO;
import com.ai.ragadb.domain.vo.DocumentVO;
import com.ai.ragadb.domain.vo.PageVO;
import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface DocumentService {

    /** 上传 PDF 并触发异步解析 */
    DocumentVO upload(Long userId, Long kbId, MultipartFile file);

    PageVO<DocumentVO> list(Long userId, Long kbId, DocumentQuery query);

    DocumentVO getDetail(Long userId, Long docId);

    /** 人工编辑元数据（title/tags 等） */
    void updateMetadata(Long userId, Long docId, DocumentUpdateDTO dto);

    /** 重新解析：删除旧向量与切块，按最新提取管线重建（章节路径等） */
    void reparse(Long userId, Long docId);

    /** 级联删除：向量 → 磁盘 → 数据库 */
    void delete(Long userId, Long docId);

    Resource getFile(Long userId, Long docId);

    DocumentStatusVO getStatus(Long userId, Long docId);

    /** 确认切块并写入向量库（REVIEW_REQUIRED → READY） */
    void index(Long userId, Long docId);

    /** READY 状态下重建向量 */
    void reindex(Long userId, Long docId);

    /** 删除知识库范围的所有会话（含消息/引用），删除知识库时调用 */
    void deleteKbConversations(Long kbId);

    List<ChunkVO> listChunks(Long userId, Long docId);

    /** 返回文献的 Markdown 原文（优先读同目录 .md 文件，缺失时回退切块拼接） */
    String getContent(Long userId, Long docId);

    long countDocuments(Long kbId);

    List<Long> listDocumentIds(Long kbId);

    /** 检索结果映射用：按 pdfId 批量查询 */
    List<com.ai.ragadb.domain.po.Document> listByPdfIds(List<String> pdfIds);

    /** 校验文献归属并返回实体 */
    com.ai.ragadb.domain.po.Document requireOwned(Long userId, Long docId);
}
