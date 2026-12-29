# Architecture

Dev Assistant AI runs as one modular Java 21 application with Spring Boot 4.1.1
and Spring AI 2.0.1. The [workflow diagram](../../README.md#how-it-works)
shows where upload and analysis share PostgreSQL and where they call models.

## HTTP entry points

| Workflow | API under `/api/v1` | Example |
|---|---|---|
| Record and inspect incidents | `/incidents` and `/incidents/{id}` | [Incidents](../../requests/incidents.http) |
| Create, list and read knowledge bases | `/knowledge-bases` and `/knowledge-bases/{id}` | [Knowledge bases](../../requests/knowledge-bases.http) |
| Assign or clear a base | `PATCH /incidents/{id}/knowledge-base` | [Association](../../requests/incident-knowledge-base.http) |
| Upload Markdown | `POST /knowledge-bases/{id}/documents` | [REST demo](../../requests/demo.http) |
| Analyze a stored incident | `POST /incidents/{id}/analysis` | [Recorded responses](../evaluation/rag-evaluation.md#rest-demonstration) |

Controllers delegate to application services. MapStruct maps incident data to REST
records. An incident can reference one knowledge base at creation or through PATCH.
This explicit association scopes retrieval. It provides no access control.

## Data and model boundaries

- Flyway manages PostgreSQL 17 and pgvector. Hibernate validates the schema.
  The [knowledge service](rag.md) normalizes and chunks Markdown in the ingestion
  workflow. It commits before embedding and saves vectors in separate transactions.
- Analysis reads an incident snapshot. With RAG enabled and a linked base, it
  looks for compatible vectors, then embeds the query and runs an exact cosine
  search. It selects whole chunks within a content budget.
- The [chat adapters](ai-integration.md) request the same structured output from
  OpenAI or Ollama. The [contract](structured-incident-analysis.md) covers strict
  conversion, semantic validation, citation IDs and one possible repair.
  Analysis and citations exist only in the response.

## Build and runtime

The [local setup](../configuration.md) uses Compose for the database. The
[Dockerfile](../../Dockerfile) builds a separate application image with a Java 21
runtime and a non-root `app` user. Build it with `docker build -t dev-assist-ai:local .`.
Inside a container, localhost refers to that container. Configure reachable database
and Ollama addresses before running the image.

[CI](../../.github/workflows/ci.yml) verifies the Maven build, runs SonarCloud
analysis and builds the image. Integration tests apply the same migrations to
isolated Testcontainers databases. [Live evaluation](../evaluation/rag-evaluation.md)
requires an explicit run.

The [GitHub Actions run](https://github.com/AlexS968/dev-assist-ai/actions/runs/52584810781)
for the historical `main` baseline at `9f3b488` completed 507 automated tests
with no failures, errors, or skipped tests.

## Roadmap

The implemented phases describe the progression of the backend.

| Phase | Scope |
|---|---|
| 0 | Engineering foundation |
| 1 | Incident REST API and persistence |
| 2 | LLM integration |
| 3 | Structured output and bounded repair |
| 4 | RAG knowledge base and grounded analysis |

Phase 5, **Controlled Operational Tool Calling**, is a possible next step.
It would start with read-only operations and explicit limits. Other future
directions include broader evaluation, AI observability, security hardening and
cloud deployment. MCP integration depends on an external client use case.
A controlled agentic investigation workflow would need supporting evaluation evidence.

See the [decision records](../adr/README.md) for the reasoning behind the current design.
