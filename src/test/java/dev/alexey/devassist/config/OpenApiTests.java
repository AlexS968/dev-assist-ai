package dev.alexey.devassist.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
class OpenApiTests {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer postgres = new PostgreSQLContainer(org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.6-pg17-bookworm").asCompatibleSubstituteFor("postgres"));

	@Autowired
	WebApplicationContext context;

	@Test
	void documentsIncidentOperationsAndSchemas() throws Exception {
		MvcResult result = MockMvcBuilders.webAppContextSetup(context).build()
				.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.info.title").value("Dev Assist AI API"))
				.andExpect(jsonPath("$.info.version").value("v1"))
				.andExpect(jsonPath("$.info.description").value("REST API for managing and analyzing software incidents"))
				.andReturn();

		String[] operations = {
				"$.paths['/api/v1/incidents'].post",
				"$.paths['/api/v1/incidents/{id}'].get",
				"$.paths['/api/v1/incidents'].get",
				"$.paths['/api/v1/incidents/{id}/status'].patch",
				"$.paths['/api/v1/incidents/{id}/analysis'].post",
				"$.paths['/api/v1/incidents/{id}/knowledge-base'].patch",
				"$.paths['/api/v1/knowledge-bases'].post",
				"$.paths['/api/v1/knowledge-bases/{id}'].get",
				"$.paths['/api/v1/knowledge-bases'].get"
		};
		for (String operation : operations) {
			jsonPath(operation + ".summary").isNotEmpty().match(result);
			jsonPath(operation + ".responses['400'].content['application/problem+json']").exists().match(result);
		}
		jsonPath(operations[0] + ".responses['201']").exists().match(result);
		for (int index = 1; index < operations.length; index++) {
			if (index != 6) jsonPath(operations[index] + ".responses['200']").exists().match(result);
		}
		jsonPath(operations[1] + ".responses['404']").exists().match(result);
		jsonPath(operations[3] + ".responses['404']").exists().match(result);
		jsonPath(operations[3] + ".responses['409']").exists().match(result);
		jsonPath(operations[5] + ".responses['404']").exists().match(result);
		jsonPath(operations[6] + ".responses['201']").exists().match(result);
		jsonPath(operations[6] + ".responses['409']").exists().match(result);
		jsonPath(operations[7] + ".responses['404']").exists().match(result);


		jsonPath(operations[4] + ".responses['404'].content['application/problem+json']").exists().match(result);
		jsonPath(operations[4] + ".responses['502'].content['application/problem+json']").exists().match(result);
		jsonPath(operations[4] + ".responses['504'].content['application/problem+json']").exists().match(result);
		jsonPath(operations[4] + ".responses['200'].content['application/json'].schema['$ref']")
				.value("#/components/schemas/IncidentAnalysisResponseDTO").match(result);
		jsonPath(operations[4] + ".requestBody").doesNotExist().match(result);
		for (String field : new String[]{"provider", "model", "promptVersion", "generatedAt", "latencyMs",
				"inputTokens", "outputTokens", "totalTokens", "attemptCount"}) {
			jsonPath("$.components.schemas.IncidentAnalysisResponseDTO.properties." + field + ".description")
					.isNotEmpty().match(result);
			jsonPath("$.components.schemas.IncidentAnalysisResponseDTO.properties." + field + ".example")
					.exists().match(result);
		}

		assertStructuredSchemas(result);
        jsonPath("$.components.schemas.IncidentAnalysisResponseDTO.properties.groundingStatus")
                .exists().match(result);
        jsonPath("$.components.schemas.IncidentAnalysisResponseDTO.properties.groundingStatus.enum")
                .value(containsInAnyOrder("RAG_DISABLED", "NO_KNOWLEDGE_BASE",
                        "NO_RELEVANT_CONTEXT", "CONTEXT_PROVIDED", "RETRIEVAL_FAILED")).match(result);
        jsonPath("$.components.schemas.IncidentAnalysisResponseDTO.properties.grounded")
                .exists().match(result);
        jsonPath("$.components.schemas.IncidentAnalysisResponseDTO.properties.citations")
                .exists().match(result);
        jsonPath("$.components.schemas.IncidentAnalysisResponseDTO.properties.retrievalInputTokens")
                .exists().match(result);
        jsonPath("$.components.schemas.IncidentAnalysisCitationDTO.properties.content")
                .doesNotExist().match(result);

		for (String schema : new String[]{"CreateIncidentRequestDTO", "IncidentResponseDTO",
				"IncidentPageResponseDTO", "UpdateIncidentStatusRequestDTO", "IncidentAnalysisResponseDTO",
				"UpdateIncidentKnowledgeBaseRequestDTO", "CreateKnowledgeBaseRequestDTO",
				"KnowledgeBaseResponseDTO", "KnowledgeBasePageResponseDTO"}) {
			jsonPath("$.components.schemas." + schema).exists().match(result);
		}
		jsonPath("$.components.schemas.CreateIncidentRequestDTO.properties.knowledgeBaseId").exists().match(result);
		jsonPath("$.components.schemas.CreateIncidentRequestDTO.required")
				.value(not(hasItem("knowledgeBaseId"))).match(result);
		jsonPath("$.components.schemas.IncidentResponseDTO.properties.knowledgeBaseId").exists().match(result);
		jsonPath("$.components.schemas.KnowledgeBaseResponseDTO.properties.documents").doesNotExist().match(result);
		jsonPath("$.components.schemas.KnowledgeBaseResponseDTO.properties.chunks").doesNotExist().match(result);
		jsonPath("$.components.schemas.IncidentPageResponseDTO.properties.items.items['$ref']")
				.value("#/components/schemas/IncidentResponseDTO").match(result);

		for (String schema : new String[]{"CreateIncidentRequestDTO", "IncidentResponseDTO"}) {
			jsonPath("$.components.schemas." + schema + ".properties.source.enum")
					.value(containsInAnyOrder("MANUAL", "API", "MONITORING")).match(result);
		}
		for (String schema : new String[]{"UpdateIncidentStatusRequestDTO", "IncidentResponseDTO"}) {
			jsonPath("$.components.schemas." + schema + ".properties.status.enum")
					.value(containsInAnyOrder("NEW", "IN_PROGRESS", "RESOLVED")).match(result);
		}
	}
	private void assertStructuredSchemas(MvcResult result) throws Exception {
		String schemas = "$.components.schemas.";
		jsonPath(schemas + "IncidentAnalysisResponseDTO.properties.content").doesNotExist().match(result);
		jsonPath(schemas + "IncidentAnalysisResponseDTO.properties.analysis['$ref']")
				.value("#/components/schemas/StructuredIncidentAnalysisDTO").match(result);
		jsonPath(schemas + "StructuredIncidentAnalysisDTO.properties.probableCauses.items['$ref']")
				.value("#/components/schemas/ProbableCauseDTO").match(result);
		jsonPath(schemas + "StructuredIncidentAnalysisDTO.properties.investigationSteps.items['$ref']")
				.value("#/components/schemas/InvestigationStepDTO").match(result);
		jsonPath(schemas + "ProbableCauseDTO.properties.likelihood.enum")
				.value(containsInAnyOrder("LOW", "MEDIUM", "HIGH")).match(result);
		jsonPath(schemas + "ProbableCauseDTO.properties.likelihood.description")
				.value("Qualitative prioritization by the model, not probability or measured confidence").match(result);
		for (String field : new String[]{"summary", "probableCauses", "investigationSteps", "uncertainties"}) {
			jsonPath(schemas + "StructuredIncidentAnalysisDTO.properties." + field + ".description").isNotEmpty().match(result);
		}
		for (String field : new String[]{"title", "explanation", "likelihood", "evidenceToCheck"}) {
			jsonPath(schemas + "ProbableCauseDTO.properties." + field + ".description").isNotEmpty().match(result);
		}
		for (String field : new String[]{"order", "action", "rationale"}) {
			jsonPath(schemas + "InvestigationStepDTO.properties." + field + ".description").isNotEmpty().match(result);
		}
		jsonPath(schemas + "StructuredIncidentAnalysisDTO.properties.summary.maxLength").value(500).match(result);
		jsonPath(schemas + "StructuredIncidentAnalysisDTO.properties.probableCauses.maxItems").value(3).match(result);
		jsonPath(schemas + "StructuredIncidentAnalysisDTO.properties.investigationSteps.maxItems").value(4).match(result);
	}


    @Test
    void documentsUploadContract() throws Exception {
        String op = "$.paths['/api/v1/knowledge-bases/{id}/documents'].post";
        String request = "$.components.schemas.DocumentUploadRequestDTO.";
        String response = "$.components.schemas.DocumentUploadResponseDTO.";
        var result = MockMvcBuilders.webAppContextSetup(context).build().perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(op + ".summary").isNotEmpty())
                .andExpect(jsonPath(op + ".requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/DocumentUploadRequestDTO"))
                .andExpect(jsonPath(request + "required").value(containsInAnyOrder("externalId", "title", "sourceType", "content")))
                .andExpect(jsonPath(request + "properties.sourceType.enum").value(containsInAnyOrder(
                        "RUNBOOK", "TROUBLESHOOTING_GUIDE", "ARCHITECTURE_NOTE")))
                .andExpect(jsonPath(request + "properties.content.maxLength").value(1_000_000))
                .andExpect(jsonPath(request + "properties.sourceUri.maxLength").value(2000))
                .andExpect(jsonPath(response + "required").value(containsInAnyOrder(
                        "documentId", "ingestionStatus", "chunkCount", "embeddingStatus")))
                .andExpect(jsonPath(response + "properties.ingestionStatus.enum").value(containsInAnyOrder(
                        "CREATED", "UPDATED", "UNCHANGED", "UPDATED_METADATA")))
                .andExpect(jsonPath(response + "properties.embeddingStatus.enum").value(containsInAnyOrder(
                        "READY", "RAG_DISABLED", "PARTIAL", "PROVIDER_FAILED"))).andReturn();
        for (String code : new String[]{"200", "201"}) {
            jsonPath(op + ".responses['" + code + "'].content['application/json'].schema['$ref']")
                    .value("#/components/schemas/DocumentUploadResponseDTO").match(result);
        }
        for (String code : new String[]{"400", "404", "409"}) {
            jsonPath(op + ".responses['" + code + "'].content['application/problem+json'].schema['$ref']")
                    .value("#/components/schemas/ProblemDetail").match(result);
        }
    }
}
