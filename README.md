# Dev Assistant AI

A payment service starts returning HTTP 503 because its database connection pool is exhausted.
The team has a runbook for this, but someone still has to find it. Dev Assistant AI searches
the service's knowledge base, asks a language model for likely causes and next steps, and
returns the analysis with a reference to the runbook. When nothing relevant is found, the response says so.

**Java 21 · Spring Boot · Spring AI · PostgreSQL · pgvector · OpenAI · Ollama**

[Run locally](#running-locally) · [REST demo](requests/demo.http) · [Architecture](docs/architecture/README.md) · [Evaluation](docs/evaluation/rag-evaluation.md)

## What a response looks like

This excerpt from a local Ollama run shows one of three hypotheses and the first investigation
step for a synthetic payment incident. The model ranks the hypothesis as `HIGH`. That label
expresses the model's judgment. It does not represent a measured probability.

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

**The model proposes. Java checks what can be checked.**

Here, the backend verified that `S1` was one of the source IDs supplied
to the model. `grounded=true` means at least one citation passed that
check. Citations apply to the whole response. They do not show which
claims a source supports or whether the diagnosis is correct.

[Full response with runtime IDs removed](docs/evaluation/examples/grounded-response.json)

An unrelated accessibility issue in the same knowledge base returned `NO_RELEVANT_CONTEXT`,
`grounded=false`, and no citations. The model still suggested general investigation steps.
[Read the second response](docs/evaluation/examples/no-relevant-context-response.json).

## How it works

Retrieval-augmented generation (RAG) connects two REST workflows.
Upload commits the document before calling the embedding provider.
`POST /api/v1/incidents/{id}/analysis` reads a saved incident without storing the answer.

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

Query embedding requires enabled RAG, a linked base and compatible vectors. Without them, analysis proceeds without sources.
If retrieval fails, analysis can still proceed without retrieved context and reports `RETRIEVAL_FAILED`. A second invalid answer ends the request.

## Engineering decisions

- **Keep model calls outside database transactions.** A slow model call should not hold a database connection. Upload commits the document first, then writes each vector separately. This adds round trips, but the document survives an embedding failure.
- **Resume incomplete uploads.** An external ID identifies a document within its knowledge base. Uploading the same normalized content reuses compatible embeddings and fills in missing ones. A change to normalized content replaces the old chunks. Check `embeddingStatus` and repeat the upload after `PARTIAL` or `PROVIDER_FAILED` to resume processing.
- **Validate model output in Java.** Both providers receive the same JSON Schema. Strict Jackson conversion and application rules catch malformed answers and inconsistent fields. Only a conversion or validation failure allows one more generation, with no new retrieval or transport retry. That extra call can increase latency and cost.
- **Resolve citations on the server.** The model returns IDs. Java rejects unknown or duplicate IDs and supplies document metadata from the selected chunks. A valid ID cannot establish source accuracy.
- **Use exact vector search.** PostgreSQL filters by knowledge base, provider, model, and dimensions. Exact cosine search is easy to inspect on a small corpus and avoids tuning an approximate index. Scanning more vectors can increase latency.

## Evaluation

Six synthetic retrieval scenarios cover two services. Four specify an expected document. The other two check unrelated input and isolation between knowledge bases.

| Embedding model | Threshold | Expected found | Forbidden hits |
|---|---:|---:|---:|
| OpenAI `text-embedding-3-small` | 0.60 | 4 of 4 | 0 |
| Ollama `nomic-embed-text` | 0.70 | 4 of 4 | 0 |

The Ollama row comes from a saved evaluation report. The original OpenAI report is unavailable, so that row comes from the project's historical evaluation notes. Zero forbidden hits means no explicitly excluded document appeared. Other results may still be irrelevant.

Both thresholds were selected on this small corpus, so these results do not predict performance on real incidents. [Method, scores, and limitations](docs/evaluation/rag-evaluation.md)

## How I build with AI

I set the scope, chose the architecture, and decided what the application
may claim about a model's answer. I used Codex for implementation and tests.

Live testing changed one of my design decisions. I initially used a
similarity threshold of 0.70 for both embedding providers. At that threshold,
OpenAI embeddings missed the relevant runbook. Since similarity scores
across embedding models are not directly comparable, I decided to configure
thresholds separately. A later evaluation with Ollama retrieved the
expected runbook at 0.70.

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

Use this API for trusted local demonstrations. Model calls are synchronous. It has no application-level authentication or authorization. Treat retrieved documents as untrusted. Live resistance to prompt injection remains untested. The thresholds need further calibration beyond the small synthetic corpus. Engineers must verify claims even when a citation is valid.

## Documentation and license

[Architecture](docs/architecture/README.md) · [Configuration](docs/configuration.md) ·
[Decisions](docs/adr/README.md) · [Evaluation](docs/evaluation/rag-evaluation.md) · [MIT License](LICENSE)
