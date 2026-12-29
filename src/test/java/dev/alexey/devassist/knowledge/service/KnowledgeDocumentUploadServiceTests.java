package dev.alexey.devassist.knowledge.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.alexey.devassist.knowledge.dto.DocumentUploadRequestDTO;
import dev.alexey.devassist.knowledge.embedding.KnowledgeEmbeddingOrchestrator;
import dev.alexey.devassist.knowledge.embedding.exception.KnowledgeEmbeddingException;
import dev.alexey.devassist.knowledge.embedding.exception.KnowledgeEmbeddingResponseException;
import dev.alexey.devassist.knowledge.embedding.exception.KnowledgeEmbeddingTimeoutException;
import dev.alexey.devassist.knowledge.enums.KnowledgeSourceType;
import dev.alexey.devassist.knowledge.exception.DocumentConflictException;
import dev.alexey.devassist.knowledge.ingestion.KnowledgeDocumentIngestionService;
import dev.alexey.devassist.knowledge.mapper.KnowledgeBaseMapper;
import dev.alexey.devassist.knowledge.model.DocumentEmbeddingStatus;
import dev.alexey.devassist.knowledge.model.KnowledgeDocumentIngestionResult;
import dev.alexey.devassist.knowledge.model.KnowledgeDocumentIngestionStatus;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class KnowledgeDocumentUploadServiceTests {
    @Test void distinguishesPersistenceDefectsFromConcurrentIngestionAndNeverEmbedsFailedWrites() {
        var ingestion = mock(KnowledgeDocumentIngestionService.class);
        var embeddings = mock(KnowledgeEmbeddingOrchestrator.class);
        var service = new KnowledgeDocumentUploadService(ingestion, Optional.of(embeddings),
                Mappers.getMapper(KnowledgeBaseMapper.class));
        var baseId = UUID.randomUUID();
        var request = new DocumentUploadRequestDTO("pool", "Pool", KnowledgeSourceType.RUNBOOK, null, "Metrics");
        var integrity = new DataIntegrityViolationException("Invalid state", new SQLException("Check failed", "23514"));
        var concurrent = new OptimisticLockingFailureException("Chunk metadata changed");
        when(ingestion.ingest(any())).thenThrow(integrity).thenThrow(concurrent);

        assertThatThrownBy(() -> service.upload(baseId, request)).isSameAs(integrity);
        assertThatThrownBy(() -> service.upload(baseId, request))
                .isInstanceOf(DocumentConflictException.class).hasCause(concurrent);
        verifyNoInteractions(embeddings);
    }

    @Test void logsOnlyInvalidResponseWithoutSensitiveFieldsOrDuplicateGatewayWarnings() {
        var ingestion = mock(KnowledgeDocumentIngestionService.class);
        var embeddings = mock(KnowledgeEmbeddingOrchestrator.class);
        var service = new KnowledgeDocumentUploadService(ingestion, Optional.of(embeddings),
                Mappers.getMapper(KnowledgeBaseMapper.class));
        var request = new DocumentUploadRequestDTO("private-key", "private-title", KnowledgeSourceType.RUNBOOK,
                "https://example.invalid/private-source", "private-content");
        var document = new KnowledgeDocumentIngestionResult(UUID.randomUUID(), UUID.randomUUID(),
                request.externalId(), KnowledgeDocumentIngestionStatus.UNCHANGED, 1, "private-hash");
        when(ingestion.ingest(any())).thenReturn(document);
        when(embeddings.embedDocument(document)).thenThrow(new KnowledgeEmbeddingResponseException())
                .thenThrow(new KnowledgeEmbeddingTimeoutException())
                .thenThrow(new KnowledgeEmbeddingException("private-provider-error"));

        Logger logger = (Logger) LoggerFactory.getLogger(KnowledgeDocumentUploadService.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (int i = 0; i < 3; i++) {
                assertThat(service.upload(document.knowledgeBaseId(), request).embeddingStatus())
                        .isEqualTo(DocumentEmbeddingStatus.PROVIDER_FAILED);
            }
            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).isEqualTo(
                        "Knowledge embedding failed: documentId=" + document.documentId() + ", category=INVALID_RESPONSE");
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
