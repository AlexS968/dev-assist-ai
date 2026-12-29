package dev.alexey.devassist.knowledge.service;

import dev.alexey.devassist.knowledge.dto.DocumentUploadRequestDTO;
import dev.alexey.devassist.knowledge.dto.DocumentUploadResponseDTO;
import dev.alexey.devassist.knowledge.embedding.KnowledgeEmbeddingOrchestrator;
import dev.alexey.devassist.knowledge.embedding.exception.KnowledgeEmbeddingException;
import dev.alexey.devassist.knowledge.embedding.exception.KnowledgeEmbeddingResponseException;
import dev.alexey.devassist.knowledge.exception.DocumentConflictException;
import dev.alexey.devassist.knowledge.ingestion.KnowledgeDocumentIngestionService;
import dev.alexey.devassist.knowledge.mapper.KnowledgeBaseMapper;
import dev.alexey.devassist.knowledge.model.DocumentEmbeddingStatus;
import dev.alexey.devassist.knowledge.model.KnowledgeDocumentIngestionResult;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class KnowledgeDocumentUploadService {
    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeDocumentUploadService.class);
    private final KnowledgeDocumentIngestionService ingestion;
    private final Optional<KnowledgeEmbeddingOrchestrator> embeddings;
    private final KnowledgeBaseMapper mapper;

    public KnowledgeDocumentUploadService(KnowledgeDocumentIngestionService ingestion,
            Optional<KnowledgeEmbeddingOrchestrator> embeddings, KnowledgeBaseMapper mapper) {
        this.ingestion = ingestion;
        this.embeddings = embeddings;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DocumentUploadResponseDTO upload(UUID id, DocumentUploadRequestDTO request) {
        var document = ingest(id, request);
        return mapper.toResponse(document, embed(document));
    }

    private KnowledgeDocumentIngestionResult ingest(UUID id, DocumentUploadRequestDTO request) {
        try {
            return ingestion.ingest(mapper.toCommand(id, request));
        } catch (DataAccessException failure) {
            // PostgreSQL lock_not_available from the NOWAIT base lock.
            if (failure instanceof OptimisticLockingFailureException
                    || (failure.getMostSpecificCause() instanceof SQLException sql
                        && "55P03".equals(sql.getSQLState()))) {
                throw new DocumentConflictException(failure);
            }
            throw failure;
        }
    }

    private DocumentEmbeddingStatus embed(KnowledgeDocumentIngestionResult document) {
        if (embeddings.isEmpty()) return DocumentEmbeddingStatus.RAG_DISABLED;
        try {
            return embeddings.get().embedDocument(document)
                    ? DocumentEmbeddingStatus.READY : DocumentEmbeddingStatus.PARTIAL;
        } catch (KnowledgeEmbeddingResponseException exception) {
            LOGGER.warn("Knowledge embedding failed: documentId={}, category=INVALID_RESPONSE", document.documentId());
            return DocumentEmbeddingStatus.PROVIDER_FAILED;
        } catch (KnowledgeEmbeddingException exception) {
            return DocumentEmbeddingStatus.PROVIDER_FAILED;
        }
    }
}
