package dev.alexey.devassist.knowledge.dto;

import dev.alexey.devassist.knowledge.enums.KnowledgeSourceType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.util.StdConverter;

public record DocumentUploadRequestDTO(
        @Schema(description = "Stable document key within this KnowledgeBase")
        @NotBlank @Size(max = 255) String externalId,
        @NotBlank @Size(max = 500) String title,
        @JsonDeserialize(converter = SourceTypeName.class)
        @NotNull KnowledgeSourceType sourceType,
        @Schema(description = "Optional nonblank metadata. Never fetched.")
        @Size(max = 2000) String sourceUri,
        @Schema(description = "Markdown text, up to 1,000,000 UTF-16 code units")
        @NotBlank @Size(max = 1_000_000) String content) {
    public DocumentUploadRequestDTO {
        rejectNul(externalId);
        rejectNul(title);
        rejectNul(sourceUri);
        rejectNul(content);
        if (sourceUri != null && sourceUri.isBlank()) {
            throw new IllegalArgumentException("Blank source URI");
        }
    }

    private static void rejectNul(String value) {
        if (value != null && value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("NUL is not allowed in document fields");
        }
    }

    // Accept enum names only. Jackson otherwise also accepts numeric ordinals.
    static final class SourceTypeName extends StdConverter<String, KnowledgeSourceType> {
        @Override
        public KnowledgeSourceType convert(String name) {
            for (var type : KnowledgeSourceType.values()) {
                if (type.name().equals(name)) return type;
            }
            return null;
        }
    }
}
