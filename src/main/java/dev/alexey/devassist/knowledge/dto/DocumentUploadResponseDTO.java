package dev.alexey.devassist.knowledge.dto;

import dev.alexey.devassist.knowledge.model.DocumentEmbeddingStatus;
import dev.alexey.devassist.knowledge.model.KnowledgeDocumentIngestionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

public record DocumentUploadResponseDTO(
        @Schema(requiredMode = REQUIRED) UUID documentId,
        @Schema(requiredMode = REQUIRED) KnowledgeDocumentIngestionStatus ingestionStatus,
        @Schema(requiredMode = REQUIRED) long chunkCount,
        @Schema(requiredMode = REQUIRED, description = "READY for a verified complete revision, PARTIAL for "
                + "incomplete or changed content, RAG_DISABLED when skipped, PROVIDER_FAILED on embedding failure")
        DocumentEmbeddingStatus embeddingStatus) {}
