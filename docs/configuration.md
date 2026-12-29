# Configuration

Start with the [local Ollama demo](../README.md#running-locally). Spring Boot reads
the process environment. Export variables in the shell or set them in the IDE.
Neither `.env` nor [`.env.example`](../.env.example) loads automatically. The latter
lists common provider settings. [application.yaml](../src/main/resources/application.yaml)
also defines database and chunking defaults.

## Database and HTTP

[Compose](../compose.yaml) starts PostgreSQL 17 with pgvector 0.8.6. Run
`docker compose up -d postgres` and check health with `docker compose ps`.
Flyway applies migrations at startup and Hibernate validates the schema.
`docker compose stop postgres` preserves data in the named volume.

| Variable | Local default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/dev_assist` | JDBC URL as seen by the application |
| `DB_USERNAME` | `dev_assist` | Local database role |
| `DB_PASSWORD` | `dev_assist` | Development value shared with Compose |

Use a trusted machine. Compose publishes port 5432 on the host. Binding the API
to loopback with `SERVER_ADDRESS=127.0.0.1` does not restrict the database port.
On port 8080, check [health](http://localhost:8080/actuator/health),
[Swagger UI](http://localhost:8080/swagger-ui/index.html) and the
[OpenAPI document](http://localhost:8080/v3/api-docs). Health cannot confirm model selection.

## Chat

| Variable | Default | Behavior |
|---|---|---|
| `AI_PROVIDER` | `openai` | Select `openai` or `ollama` |
| `OPENAI_API_KEY` | No fallback | Required for OpenAI chat or enabled OpenAI embeddings |
| `OPENAI_MODEL` | `gpt-6-luna` | OpenAI chat model |
| `OLLAMA_MODEL` | `qwen3:14b` | Ollama chat model |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | Shared by both Ollama clients |
| `AI_PROMPT_VERSION` | `incident-analysis-v3` | Only supported runtime version |
| `AI_MAX_OUTPUT_TOKENS` | `1000` | 1–16,384 per generation attempt |
| `AI_TIMEOUT` | `60s` | Chat transport timeout per attempt |

Both chat models must support native structured output. OpenAI receives
`maxCompletionTokens`, which can include reasoning tokens. Ollama receives
`num_predict` with `think=false`. A short budget can truncate JSON. One
[repair](architecture/ai-integration.md#controlled-structured-output-repair)
can spend another full timeout and output budget. A timeout does not trigger repair.

## Embeddings

| Variable | Default | Behavior |
|---|---|---|
| `RAG_ENABLED` | `false` | Enables embedding and retrieval. Upload still works when disabled |
| `RAG_EMBEDDING_PROVIDER` | `openai` | Select `openai` or `ollama` independently of chat |
| `OPENAI_EMBEDDING_MODEL` | `text-embedding-3-small` | OpenAI embedding model |
| `OLLAMA_EMBEDDING_MODEL` | `nomic-embed-text` | Install locally before use |
| `RAG_EMBEDDING_DIMENSIONS` | `768` | Fixed by the database schema |
| `RAG_EMBEDDING_TIMEOUT` | `20s` | Per batch or query embedding call |
| `RAG_EMBEDDING_BATCH_SIZE` | `32` | 1–256 chunks per batch |
| `RAG_EMBEDDING_MAX_CHUNKS_PER_RUN` | `500` | 1–10,000 candidates per run |

Both timeout settings accept durations from 1 to 2,147,483,647 milliseconds.
OpenAI chat uses a whole-call timeout. The separate OpenAI embedding client
receives its own SDK timeout. Ollama sets connect and blocking read timeouts.
Multiple reads, multiple batches or repair can extend total request time.

With RAG enabled, the embedding provider receives document chunks and incident
queries. The chat provider receives incident text and any selected sources.
OpenAI calls can incur charges. Keep keys out of Git and logs. For local inference,
select Ollama twice and verify both installed models with `ollama list`.

## Chunking, search and context

| Variable | Default | Range or role |
|---|---|---|
| `RAG_CHUNK_MAX_CHARS` | `1500` | 200–10,000 UTF-16 code units |
| `RAG_CHUNK_OVERLAP_CHARS` | `200` | Zero to one less than the chunk limit |
| `RAG_RETRIEVAL_TOP_K` | `5` | 1 through the configured maximum |
| `RAG_RETRIEVAL_MAX_TOP_K` | `20` | 1–100 |
| `RAG_RETRIEVAL_OPENAI_SIMILARITY_THRESHOLD` | `0.60` | 0–1 for OpenAI embeddings |
| `RAG_RETRIEVAL_OLLAMA_SIMILARITY_THRESHOLD` | `0.70` | 0–1 for Ollama embeddings |
| `RAG_MAX_CONTEXT_CHARS` | `6000` | 500–50,000 UTF-16 code units of source content |
| `RAG_MAX_CONTEXT_CHUNKS` | `5` | 1–20 whole chunks, no more than `RAG_RETRIEVAL_MAX_TOP_K`. |

The embedding provider selects the inclusive similarity threshold. Changing the
embedding profile can leave a base with no compatible vectors. Repeat the current
upload to prepare missing vectors and check [embedding status](architecture/rag.md#local-rest-demonstration).
Search limits apply before the context budget. See the [threshold sweeps](evaluation/rag-evaluation.md).
