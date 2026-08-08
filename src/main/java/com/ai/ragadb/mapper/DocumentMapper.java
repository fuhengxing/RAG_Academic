package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.Document;
import com.ai.ragadb.domain.query.DocumentQuery;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface DocumentMapper {

    int insert(@Param("doc") Document doc);

    Document selectById(@Param("id") Long id);

    Document selectByPdfId(@Param("pdfId") String pdfId);

    /** 检索结果映射用：按 pdfId 批量查询（含状态，用于过滤未就绪文献） */
    List<Document> selectByPdfIds(@Param("pdfIds") List<String> pdfIds);

    /** 分页查询知识库下的文献（关键字/状态过滤） */
    List<Document> selectPage(@Param("userId") Long userId,
                              @Param("knowledgeBaseId") Long knowledgeBaseId,
                              @Param("query") DocumentQuery query,
                              @Param("offset") int offset);

    long countPage(@Param("userId") Long userId,
                   @Param("knowledgeBaseId") Long knowledgeBaseId,
                   @Param("query") DocumentQuery query);

    /** 查询知识库下全部文献（级联删除用） */
    List<Document> selectByKbId(@Param("userId") Long userId,
                                @Param("knowledgeBaseId") Long knowledgeBaseId);

    long countByKbId(@Param("knowledgeBaseId") Long knowledgeBaseId);

    /** 级联删除用：查询知识库下的文献id */
    List<Long> selectIdsByKbId(@Param("knowledgeBaseId") Long knowledgeBaseId);

    int updateStatus(@Param("pdfId") String pdfId,
                     @Param("status") String status,
                     @Param("errorMessage") String errorMessage);

    int updateChunkCount(@Param("pdfId") String pdfId, @Param("chunkCount") Integer chunkCount);

    int updateMdPath(@Param("pdfId") String pdfId, @Param("mdPath") String mdPath);

    int markIndexed(@Param("pdfId") String pdfId);

    /** 更新元数据（LLM 抽取结果） */
    int updateMetadata(@Param("id") Long id,
                       @Param("title") String title,
                       @Param("authors") String authors,
                       @Param("abstractContent") String abstractContent,
                       @Param("keywords") String keywords,
                       @Param("journal") String journal,
                       @Param("publicationYear") Integer publicationYear,
                       @Param("metadataSource") String metadataSource);

    /** 更新人工编辑的元数据与标签 */
    int updateMetadataManual(@Param("id") Long id,
                             @Param("title") String title,
                             @Param("authors") String authors,
                             @Param("abstractContent") String abstractContent,
                             @Param("keywords") String keywords,
                             @Param("journal") String journal,
                             @Param("publicationYear") Integer publicationYear,
                             @Param("tags") String tags,
                             @Param("metadataSource") String metadataSource);

    int deleteById(@Param("id") Long id);
}
