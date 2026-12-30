# Dev Assistant AI

The Payment API starts returning HTTP 503, and HikariCP reports timeouts
while waiting for a database connection. The team has a runbook for pool
exhaustion, but someone still has to find it and check whether it applies.

Dev Assistant AI searches the service’s knowledge base and asks a language
model to suggest likely causes and what to check next. The response includes
the retrieval status and any sources the model cited.

**Java 21 · Spring Boot · Spring AI · PostgreSQL · pgvector · OpenAI · Ollama**

[Run locally](#running-locally) · [REST demo](requests/demo.http) · [Architecture](docs/architecture/README.md) · [Evaluation](docs/evaluation/rag-evaluation.md)

## What a response looks like

In this synthetic incident, a local model running through Ollama suggested
three possible causes. The excerpt shows one of them and the first step
in the investigation. The `HIGH` rating reflects the model’s qualitative
judgment of likelihood. It does not represent a measured probability.

```json
{
  "analysis": {
    "probableCauses": [{
      "title": "Blocking queries or transactions",
      "likelihood": "HIGH",
      "evidenceToCheck": [
        "Identify idle-in-transaction sessions in PostgreSQL."
      ]
    }],
    "investigationSteps": [{
      "order": 1,
      "action": "Inspect HikariCP metrics for active, idle, and pending connections."
    }]
  },
  "provider": "ollama",
  "model": "qwen3:14b",
  "groundingStatus": "CONTEXT_PROVIDED",
  "grounded": true,
  "citations": [{
    "sourceId": "S1",
    "externalId": "payment-pool-runbook",
    "similarity": 0.859279599018099
  }]
}
```

`groundingStatus=CONTEXT_PROVIDED` means the model received source text.
In this example, the model cited `S1`. Java verified that the ID belonged
to a source supplied for this request. The API sets `grounded=true` when
at least one citation passes that check.

The citation applies to the whole response. It doesn’t tell me which of
the three hypotheses the runbook supports or whether a blocking query
actually caused the timeouts.

[Full response with runtime IDs removed](docs/evaluation/examples/grounded-response.json)

For an unrelated accessibility issue in the same knowledge base, the [second response](docs/evaluation/examples/no-relevant-context-response.json)
reported `NO_RELEVANT_CONTEXT`, `grounded=false`, and no citations. The
model still suggested general investigation steps.

## How it works

Two REST workflows share a PostgreSQL database. The upload service commits
the document and its chunks before requesting embeddings. When you call
`POST /api/v1/incidents/{id}/analysis`, the backend reads the saved incident
and uses retrieval-augmented generation (RAG) when source material is
available. It returns the analysis without storing it.

```mermaid
flowchart TD
    U["REST upload"] --> V["Validate, normalize and hash"]
    V --> D["Commit document and chunks"]
    D -->|RAG enabled| E["Embed pending chunks"]
    D --> DB[("PostgreSQL + pgvector")]
    E -->|Separate writes| DB
    I["Incident and linked base"] --> A{"Retrieval possible?"}
    A -->|Yes| Q["Embed query"]
    Q --> S["Filter by base, profile, and threshold<br/>Rank by exact cosine similarity"]
    DB -.-> S
    S --> B["Select whole chunks within limits"]
    A -->|No| N["No context"]
    B -->|None selected| N
    B -->|Source IDs and text| G["Structured generation<br/>OpenAI or Ollama"]
    N --> G
    G --> C["Strict conversion, semantic checks<br/>and citation ID validation"]
    C -->|First failure here only| R["Repair once"]
    R -->|Same context| G
    C -->|Valid| M["Resolve citation metadata"]
    M --> O["Structured REST response"]
```

The backend embeds the query only when RAG is enabled, the incident has
a linked knowledge base, and compatible vectors exist. Otherwise, analysis
continues without sources. If retrieval fails, the model can still suggest
next steps without sources. The response then reports `RETRIEVAL_FAILED`.

## Engineering decisions

- **Keep model calls outside database transactions.** A slow model call should not hold a database connection. Upload commits the document first, then writes each vector separately. This adds round trips, but the document survives an embedding failure.
- **Resume unfinished embedding work.** If `embeddingStatus` is `PARTIAL` or `PROVIDER_FAILED`, upload the document again with the same external ID in the same knowledge base. When the normalized content is unchanged, the service reuses compatible embeddings and resumes the remaining work. Changed content replaces the old chunks.
- **Validate model output in Java.** Both providers receive the same JSON Schema. Strict Jackson conversion and application rules catch malformed answers and inconsistent fields. Only a conversion or validation failure allows one more generation attempt. It reuses the same context without another search or a transport retry. The extra call can increase latency and cost. A second invalid answer ends the request.
- **Resolve citations on the server.** The model returns IDs. Java rejects unknown or duplicate IDs and looks up the document metadata for each citation in the selected chunks.
- **Use exact vector search.** PostgreSQL filters by knowledge base, provider, model, and dimensions. Exact cosine search is easy to inspect on a small corpus and avoids tuning an approximate index. Scanning more vectors can increase latency.

## Evaluation

The retrieval evaluation uses six synthetic scenarios across two services.
Four specify an expected document. The other two check an unrelated query
and isolation between knowledge bases. Each scenario also identifies
documents that must stay out of the results.

| Embedding model | Threshold | Expected document found | Chunks from excluded documents |
|---|---:|---:|---:|
| OpenAI `text-embedding-3-small` | 0.60 | 4 of 4 | 0 |
| Ollama `nomic-embed-text` | 0.70 | 4 of 4 | 0 |

At the 0.70 threshold, four of the eight chunks returned in the Ollama run
came from the expected documents. The other four had no positive relevance
label. None came from an explicitly excluded document.

The Ollama figures come from a saved report. The original OpenAI report
is unavailable, so the OpenAI figures come from historical project notes.
Both thresholds were selected on this small corpus. The results don’t
measure diagnostic accuracy or predict performance on real incidents.

[Method, scores, and limitations](docs/evaluation/rag-evaluation.md)

## How I build with AI

I initially used a similarity threshold of 0.70 for both embedding providers.
In a live test with OpenAI embeddings, the search missed the runbook.
Since similarity scores from different embedding models aren’t directly
comparable, I decided to configure the thresholds separately. A later
evaluation with Ollama retrieved the expected runbook at 0.70.

I set the scope and decided what the application may claim about a model’s
answer. I compared several architecture options with ChatGPT and chose
which one to build. I used Codex for implementation and tests.

## Running locally

Use Java 21, Docker with Docker Compose, Ollama, and IntelliJ IDEA with HTTP Client support. Run the commands from the repository root in a Bash-compatible shell. The Maven Wrapper is included.

If Ollama is offline, start `ollama serve` in a separate terminal. The application never downloads models. Install any missing models and start PostgreSQL with pgvector on port 5432.

```bash
ollama pull qwen3:14b
ollama pull nomic-embed-text
docker compose up -d postgres
docker compose ps
```

Wait for PostgreSQL to be healthy and make sure port 8080 is free. Chat defaults to OpenAI
and RAG defaults to disabled. Spring Boot does not load `.env` automatically. This command
selects local Ollama for both providers and requires no OpenAI key.

```bash
env -u OPENAI_API_KEY SERVER_ADDRESS=127.0.0.1 \
  AI_PROVIDER=ollama OLLAMA_MODEL=qwen3:14b \
  OLLAMA_BASE_URL=http://localhost:11434 \
  RAG_ENABLED=true RAG_EMBEDDING_PROVIDER=ollama \
  OLLAMA_EMBEDDING_MODEL=nomic-embed-text \
  RAG_EMBEDDING_DIMENSIONS=768 \
  RAG_RETRIEVAL_OLLAMA_SIMILARITY_THRESHOLD=0.70 \
  AI_PROMPT_VERSION=incident-analysis-v3 \
  AI_MAX_OUTPUT_TOKENS=1000 AI_TIMEOUT=60s \
  ./mvnw spring-boot:run
```

In another terminal, run `curl http://localhost:8080/actuator/health`. Look for `UP` and confirm
that the process on port 8080 is the one you just started. Health alone cannot identify the providers.

Run [demo.http](requests/demo.http) in order in IntelliJ. Each run creates a fresh knowledge base.

1. Create a knowledge base for the Payment Service.
2. Upload and embed the runbook. Check for `READY`.
3. Create an incident about HTTP 503 and HikariCP timeouts.
4. Analyze it. The recorded run returned `CONTEXT_PROVIDED` and `grounded=true`.
5. Create an unrelated accessibility incident in the same base.
6. Analyze it. The recorded run returned `NO_RELEVANT_CONTEXT` and `grounded=false`.

Model output and similarity scores can vary. See [configuration](docs/configuration.md) and [upload recovery](docs/architecture/rag.md#local-rest-demonstration).

## Tests and CI

500+ automated tests run in CI without model calls. Run `./mvnw clean verify` with Docker running. Testcontainers starts isolated PostgreSQL databases with pgvector. Unit tests, Spring context tests, OpenAPI checks, and REST integration tests cover RAG with mocked AI providers.

[GitHub Actions](https://github.com/AlexS968/dev-assist-ai/actions) verifies the Maven build, runs SonarCloud analysis, and builds the Docker image without publishing or deploying it. [Live evaluation](docs/evaluation/rag-evaluation.md#explicit-live-run) is optional and separate.

## Limitations

This API is intended for trusted local demonstrations. Model calls are
synchronous, and the application has no authentication or authorization
layer.

Treat retrieved documents as untrusted input. Resistance to prompt injection
has yet to be tested with live model calls. The retrieval thresholds need
further calibration on a broader corpus, and an engineer still needs to
verify the model’s claims even when the citations are valid.

## Documentation and license

[Architecture](docs/architecture/README.md) · [Configuration](docs/configuration.md) ·
[Decisions](docs/adr/README.md) · [Evaluation](docs/evaluation/rag-evaluation.md) · [MIT License](LICENSE)
