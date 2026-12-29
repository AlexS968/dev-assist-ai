package dev.alexey.devassist.knowledge.controller;

import dev.alexey.devassist.knowledge.dto.DocumentUploadRequestDTO;
import dev.alexey.devassist.knowledge.embedding.EmbeddingProfile;
import dev.alexey.devassist.knowledge.embedding.KnowledgeEmbeddingGateway;
import dev.alexey.devassist.knowledge.embedding.KnowledgeEmbeddingOrchestrator;
import dev.alexey.devassist.knowledge.embedding.KnowledgeEmbeddingRequest;
import dev.alexey.devassist.knowledge.embedding.KnowledgeEmbeddingResult;
import dev.alexey.devassist.knowledge.embedding.KnowledgeEmbeddingVector;
import dev.alexey.devassist.knowledge.embedding.exception.KnowledgeEmbeddingTimeoutException;
import dev.alexey.devassist.knowledge.embedding.persistence.KnowledgeEmbeddingWriter;
import dev.alexey.devassist.knowledge.entity.KnowledgeBase;
import dev.alexey.devassist.knowledge.enums.KnowledgeSourceType;
import dev.alexey.devassist.knowledge.ingestion.KnowledgeDocumentIngestionService;
import dev.alexey.devassist.knowledge.model.IngestKnowledgeDocumentCommand;
import dev.alexey.devassist.knowledge.model.KnowledgeDocumentIngestionResult;
import dev.alexey.devassist.knowledge.repository.KnowledgeBaseRepository;
import dev.alexey.devassist.knowledge.repository.KnowledgeChunkRepository;
import dev.alexey.devassist.knowledge.repository.KnowledgeDocumentRepository;
import dev.alexey.devassist.knowledge.service.KnowledgeDocumentUploadService;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(properties = {"app.ai.provider=ollama", "app.rag.enabled=true",
        "app.rag.embedding.provider=ollama", "app.rag.embedding.max-chunks-per-run=1"})
class DocumentUploadTests {
    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.6-pg17-bookworm").asCompatibleSubstituteFor("postgres"));
    @Autowired KnowledgeBaseRepository bases;
    @Autowired KnowledgeDocumentRepository documents;
    @Autowired KnowledgeChunkRepository chunks;
    @MockitoSpyBean KnowledgeDocumentIngestionService ingestion;
    @Autowired EmbeddingProfile profile;
    @Autowired JsonMapper jsonMapper;
    @Autowired KnowledgeDocumentUploadService uploads;
    @Autowired KnowledgeEmbeddingOrchestrator orchestrator;
    @Autowired TransactionTemplate transactions;
    @MockitoBean KnowledgeEmbeddingGateway gateway;
    @MockitoSpyBean KnowledgeEmbeddingWriter writer;
    private MockMvc mvc;
    private UUID baseId;

    @BeforeEach void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        baseId = newBase();
    }

    private UUID newBase() {
        return bases.saveAndFlush(new KnowledgeBase("pool-" + UUID.randomUUID(), "Pool", null)).getId();
    }

    private KnowledgeEmbeddingResult vector() {
        float[] values = new float[768];
        values[0] = 1;
        return new KnowledgeEmbeddingResult(List.of(new KnowledgeEmbeddingVector(values)),
                "ollama", "nomic-embed-text", 768, 2, Duration.ZERO);
    }

    private UUID upload(String text, String type, String status, String embedding, int count) throws Exception {
        var result = mvc.perform(post("/api/v1/knowledge-bases/{id}/documents", baseId)
                .contentType("application/json").content("""
                        {"externalId":"b","title":"Pool","sourceType":"%s","content":"%s"}
                        """.formatted(type, text)))
                .andExpect(status().is(status.equals("CREATED") ? 201 : 200))
                .andExpect(jsonPath("$.ingestionStatus").value(status))
                .andExpect(jsonPath("$.chunkCount").value(count))
                .andExpect(jsonPath("$.embeddingStatus").value(embedding)).andReturn();
        String id = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.documentId");
        var stored = documents.findByKnowledgeBase_IdAndExternalId(baseId, "b").orElseThrow();
        assertThat(stored.getId()).hasToString(id);
        return stored.getId();
    }

    private KnowledgeDocumentIngestionResult ingest(String key, String content) {
        return ingestion.ingest(new IngestKnowledgeDocumentCommand(baseId, key, key,
                KnowledgeSourceType.RUNBOOK, null, content));
    }

    @ParameterizedTest
    @ValueSource(strings = {"externalId", "title", "sourceUri", "content"})
    void rejectsNulBeforeIngestion(String field) throws Exception {
        var fields = new HashMap<String, String>();
        fields.put("externalId", "private-key");
        fields.put("title", "private-title");
        fields.put("sourceUri", "https://example.invalid/private-source");
        fields.put("content", "private-content");
        fields.put("sourceType", "RUNBOOK");
        fields.put(field, "private-prefix\0private-suffix");
        long documentCount = documents.count();
        long chunkCount = chunks.count();

        String body = mvc.perform(post("/api/v1/knowledge-bases/{id}/documents", baseId)
                .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsBytes(fields)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.detail").value("Failed to read request"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("private-", "example.invalid", "SQL", "Exception", "stackTrace", "org.hibernate");
        assertThat(documents.count()).isEqualTo(documentCount);
        assertThat(chunks.count()).isEqualTo(chunkCount);
        verifyNoInteractions(ingestion, gateway);
    }

    @ParameterizedTest
    @CsvSource({"ollama,other-model", "openai,nomic-embed-text"})
    void replacesOnlyIncompatibleEmbeddingsOnUnchangedUpload(String provider, String model) throws Exception {
        var document = ingestion.ingest(new IngestKnowledgeDocumentCommand(baseId, "b", "Pool",
                KnowledgeSourceType.RUNBOOK, null, "pool"));
        UUID id = document.documentId();
        var original = chunks.findByDocument_IdOrderByChunkIndexAsc(id).getFirst();
        float[] previous = new float[768];
        previous[1] = 1;
        original.setEmbedding(previous, new EmbeddingProfile(provider, model, 768), Instant.now());
        chunks.saveAndFlush(original);

        assertThat(chunks.isDocumentReady(baseId, id, document.contentHash(), 1, provider, model, 768)).isTrue();
        assertThat(chunks.isDocumentReady(baseId, id, document.contentHash(), 1,
                profile.provider(), profile.model(), profile.dimensions())).isFalse();
        var replacement = vector();
        when(gateway.embed(any())).thenReturn(replacement);
        assertThat(upload("pool", "RUNBOOK", "UNCHANGED", "READY", 1)).isEqualTo(id);
        verify(gateway).embed(any());
        assertThat(documents.findById(id).orElseThrow().getContentHash()).isEqualTo(document.contentHash());
        var current = chunks.findByDocument_IdOrderByChunkIndexAsc(id).getFirst();
        assertThat(current.getId()).isEqualTo(original.getId());
        assertThat(current.getContentHash()).isEqualTo(original.getContentHash());
        assertThat(current.getEmbeddingProvider()).isEqualTo(profile.provider());
        assertThat(current.getEmbeddingModel()).isEqualTo(profile.model());
        assertThat(current.getEmbeddingDimensions()).isEqualTo(profile.dimensions());
        assertThat(current.getEmbedding()).containsExactly(replacement.vectors().getFirst().values());

        assertThat(upload("pool", "RUNBOOK", "UNCHANGED", "READY", 1)).isEqualTo(id);
        verifyNoMoreInteractions(gateway);
    }

    @Test void scopeAndLimitSurviveRetries() throws Exception {
        var pending = ingest("a", "pending");
        var wrongBase = new KnowledgeDocumentIngestionResult(pending.documentId(), newBase(), "a",
                pending.status(), 1, pending.contentHash());
        assertThat(orchestrator.embedDocument(wrongBase)).isFalse();
        when(gateway.embed(any())).thenAnswer(call -> {
            assertThat(call.getArgument(0, KnowledgeEmbeddingRequest.class).texts())
                    .isNotEmpty()
                    .doesNotContain("pending");
            return vector();
        });
        upload("pool", "RUNBOOK", "CREATED", "READY", 1);
        assertThat(chunks.findByDocument_IdOrderByChunkIndexAsc(pending.documentId()).getFirst().getEmbedding()).isNull();
        String longer = "a".repeat(1600);
        UUID id = upload(longer, "RUNBOOK", "UPDATED", "PARTIAL", 2);
        var first = chunks.findByDocument_IdOrderByChunkIndexAsc(id);
        assertThat(first.getFirst().getEmbedding()).isNotNull();
        assertThat(first.getLast().getEmbedding()).isNull();
        assertThat(upload(longer, "RUNBOOK", "UNCHANGED", "READY", 2)).isEqualTo(id);
        verify(gateway, times(3)).embed(any());
    }

    @Test void unchangedAndMetadataUpdatesKeepCompatibleChunks() throws Exception {
        when(gateway.embed(any())).thenReturn(vector());
        UUID id = upload("pool", "RUNBOOK", "CREATED", "READY", 1);
        var before = chunks.findByDocument_IdOrderByChunkIndexAsc(id).getFirst();
        var timestamp = documents.findById(id).orElseThrow().getUpdatedAt();
        assertThat(upload("pool", "RUNBOOK", "UNCHANGED", "READY", 1)).isEqualTo(id);
        assertThat(documents.findById(id).orElseThrow().getUpdatedAt()).isEqualTo(timestamp);
        assertThat(upload("pool", "ARCHITECTURE_NOTE", "UPDATED_METADATA", "READY", 1)).isEqualTo(id);
        var after = chunks.findByDocument_IdOrderByChunkIndexAsc(id).getFirst();
        assertThat(after.getMetadata()).containsEntry("sourceType", "ARCHITECTURE_NOTE");
        assertThat(after.getId()).isEqualTo(before.getId());
        assertThat(after.getContentHash()).isEqualTo(before.getContentHash());
        assertThat(after.getEmbeddedAt()).isEqualTo(before.getEmbeddedAt());
        assertThat(upload("replacement", "RUNBOOK", "UPDATED", "READY", 1)).isEqualTo(id);
        assertThat(chunks.existsById(before.getId())).isFalse();
        verify(gateway, times(2)).embed(any());
    }

    @Test void suspendedCallerAndCommittedUnlockedIngestion() {
        when(gateway.embed(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            transactions.executeWithoutResult(tx -> {
                assertThat(bases.lockForIngestion(baseId)).isPresent();
                var doc = documents.findByKnowledgeBase_IdAndExternalId(baseId, "b").orElseThrow();
                assertThat(chunks.countByDocument_Id(doc.getId())).isOne();
            });
            return vector();
        });
        transactions.executeWithoutResult(tx -> {
            var result = uploads.upload(baseId, new DocumentUploadRequestDTO("b", "Pool",
                    KnowledgeSourceType.RUNBOOK, null, "pool"));
            assertThat(result.embeddingStatus().name()).isEqualTo("READY");
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            tx.setRollbackOnly();
        });
        verify(gateway).embed(any());
        assertThat(documents.findByKnowledgeBase_IdAndExternalId(baseId, "b")).isPresent();
    }

    @Test void timeoutInvalidResponseAndOptimisticConflictCanResume() throws Exception {
        when(gateway.embed(any())).thenThrow(new KnowledgeEmbeddingTimeoutException())
                .thenReturn(null, vector(), vector());
        upload("pool", "RUNBOOK", "CREATED", "PROVIDER_FAILED", 1);
        upload("pool", "RUNBOOK", "UNCHANGED", "PROVIDER_FAILED", 1);
        doThrow(new OptimisticLockingFailureException("conflict")).doCallRealMethod()
                .when(writer).write(any(), any(), any());
        upload("pool", "RUNBOOK", "UNCHANGED", "PARTIAL", 1);
        upload("pool", "RUNBOOK", "UNCHANGED", "READY", 1);
    }

    @Test void newerFullyEmbeddedRevisionCannotSatisfyOriginalUpload() throws Exception {
        when(gateway.embed(any())).thenAnswer(call -> {
            var newer = ingest("b", "replacement");
            assertThat(orchestrator.embedDocument(newer)).isTrue();
            return vector();
        }).thenReturn(vector());
        upload("pool", "RUNBOOK", "CREATED", "PARTIAL", 1);
    }

    @Test void missingChunkPreventsReadiness() throws Exception {
        when(gateway.embed(any())).thenAnswer(call -> {
            var doc = documents.findByKnowledgeBase_IdAndExternalId(baseId, "b").orElseThrow();
            transactions.executeWithoutResult(tx -> chunks.deleteByDocumentId(doc.getId()));
            return vector();
        });
        upload("pool", "RUNBOOK", "CREATED", "PARTIAL", 1);
    }
}
