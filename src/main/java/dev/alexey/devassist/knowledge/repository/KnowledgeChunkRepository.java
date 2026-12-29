package dev.alexey.devassist.knowledge.repository;

import dev.alexey.devassist.knowledge.entity.KnowledgeChunk;
import dev.alexey.devassist.knowledge.embedding.KnowledgeChunkEmbeddingCandidate;
import java.util.UUID;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;

public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunk, UUID> {
    long countByDocument_Id(UUID documentId);
    List<KnowledgeChunk> findByDocument_IdOrderByChunkIndexAsc(UUID documentId);
    @Modifying
    @Query("delete from KnowledgeChunk chunk where chunk.document.id = :documentId")
    void deleteByDocumentId(UUID documentId);

    String CANDIDATES = """
            select new dev.alexey.devassist.knowledge.embedding.KnowledgeChunkEmbeddingCandidate(
                chunk.id, chunk.document.knowledgeBase.id, chunk.content, chunk.contentHash)
            from KnowledgeChunk chunk
            where chunk.document.knowledgeBase.id = :knowledgeBaseId
              and (chunk.embedding is null or chunk.embeddingProvider <> :provider
                   or chunk.embeddingModel <> :model or chunk.embeddingDimensions <> :dimensions)
            """;
    String CHUNK_ORDER = " order by chunk.document.id, chunk.chunkIndex, chunk.id";

    @Query(CANDIDATES + CHUNK_ORDER)
    List<KnowledgeChunkEmbeddingCandidate> findEmbeddingCandidates(UUID knowledgeBaseId,
            String provider, String model, int dimensions, Pageable pageable);

    @Query(CANDIDATES + " and chunk.document.id = :documentId and chunk.document.contentHash = :hash" + CHUNK_ORDER)
    List<KnowledgeChunkEmbeddingCandidate> findDocumentCandidates(UUID knowledgeBaseId, UUID documentId,
            String hash, String provider, String model, int dimensions, Pageable pageable);

    @Query("""
            select count(c) > 0 and count(c) = :expected
                and count(c) filter (where c.embedding is not null and c.embeddingProvider = :provider
                    and c.embeddingModel = :model and c.embeddingDimensions = :dimensions) = :expected
            from KnowledgeChunk c
            where c.document.knowledgeBase.id = :knowledgeBaseId
                and c.document.id = :documentId and c.document.contentHash = :hash
            """)
    boolean isDocumentReady(UUID knowledgeBaseId, UUID documentId, String hash, long expected,
            String provider, String model, int dimensions);
}
