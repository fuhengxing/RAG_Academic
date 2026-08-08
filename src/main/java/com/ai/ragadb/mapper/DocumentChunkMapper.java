package com.ai.ragadb.mapper;

import com.ai.ragadb.domain.po.DocumentChunk;
import com.ai.ragadb.rag.model.Bm25DocChunk;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface DocumentChunkMapper {

    int batchInsert(@Param("chunks") List<DocumentChunk> chunks);

    int insert(@Param("chunk") DocumentChunk chunk);

    List<DocumentChunk> selectByDocumentId(@Param("documentId") Long documentId);

    List<DocumentChunk> selectEnabledByDocumentId(@Param("documentId") Long documentId);

    List<Bm25DocChunk> selectEnabledByKnowledgeBaseId(@Param("knowledgeBaseId") Long knowledgeBaseId);

    DocumentChunk selectById(@Param("id") Long id);

    int updateContentAndEnabled(@Param("id") Long id,
                                @Param("content") String content,
                                @Param("enabled") Boolean enabled,
                                @Param("status") String status,
                                @Param("pageNumber") Integer pageNumber,
                                @Param("sectionPath") String sectionPath,
                                @Param("metadataJson") String metadataJson);

    int updateStatusByDocumentId(@Param("documentId") Long documentId,
                                 @Param("status") String status);

    int updateIndexed(@Param("id") Long id,
                      @Param("vectorDocId") String vectorDocId);

    int increaseChunkIndexFrom(@Param("documentId") Long documentId,
                               @Param("fromIndex") Integer fromIndex);

    int clearVectorDocIdForDisabled(@Param("documentId") Long documentId);

    int deleteByDocumentId(@Param("documentId") Long documentId);

    int deleteById(@Param("id") Long id);

    int countByDocumentId(@Param("documentId") Long documentId);
}
