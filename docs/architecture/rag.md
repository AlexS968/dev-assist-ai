# Document ingestion, retrieval and grounded analysis

A KnowledgeBase holds controlled documentation for one application or system. Its stable `key`
identifies the system. `name` is display text. Documents are scoped to a base, and chunks belong to
documents. The same `external_id` can appear in different bases, but not twice within one base. An
empty KnowledgeBase is valid. Database foreign keys cascade deletion from base to document to
chunk.

The provider-neutral `KnowledgeDocumentIngestionService` accepts a command containing a
KnowledgeBase UUID, external ID, title, source type, optional source URI and Markdown content. It
reads neither local files nor URLs. LLM responses and incident descriptions are never automatically
treated as documentation.

## Local REST demonstration

`POST /api/v1/knowledge-bases/{id}/documents` accepts JSON with nonblank
`externalId` (255), `title` (500), Markdown `content` (1,000,000 UTF-16 code units)
and `sourceType` (`RUNBOOK`, `TROUBLESHOOTING_GUIDE` or `ARCHITECTURE_NOTE`).
Text fields must exclude NUL characters. Optional `sourceUri` is nonblank metadata up to 2,000 characters.

The response contains `documentId`, `ingestionStatus`, `chunkCount` and
`embeddingStatus`. HTTP 201 means created and 200 means an existing document.
Both indicate committed ingestion. Invalid requests return 400, unknown bases
404 and concurrent ingestion conflicts 409. Errors use ProblemDetail.

- `READY` means the saved revision has all expected compatible vectors at verification time.
- `PARTIAL` means the limit, missing chunks or concurrent changes prevented verification.
- `RAG_DISABLED` means ingestion completed without embedding.
- `PROVIDER_FAILED` covers transport errors, timeouts and invalid provider responses.

Repeat the same upload to resume incomplete work if its content is still current.
See [ADR-009](../adr/ADR-009-rest-document-ingestion.md) for concurrency and retry limits.

Follow the [local setup](../../README.md#running-locally) and run
[demo.http](../../requests/demo.http) in order. If upload returns 409, check
which revision should win before resubmitting. A repeat request with older
content can replace a newer document. Never expose this API publicly.

## Normalization and hashing

Before persistence, input is limited to 1,000,000 UTF-16 code units. Normalization applies Unicode
NFC, converts CRLF and CR to LF, removes trailing spaces and tabs outside fenced code blocks,
removes leading and trailing empty lines, and limits internal runs to two empty lines. Markdown
headings, lists, punctuation, case and fenced code contents are preserved. HTML is not sanitized.
The normalized result must be nonblank. SHA-256 of its UTF-8 bytes is stored as a lowercase
64-character document hash. Each chunk's hash uses its exact stored content. Repeating the same
input produces the same hashes.

## Chunking

Defaults are `app.rag.chunking.max-chars=1500` and `overlap-chars=200`, overridable by
`RAG_CHUNK_MAX_CHARS` and `RAG_CHUNK_OVERLAP_CHARS`. The maximum must be 200–10000. Overlap must be
nonnegative and smaller than maximum. The deterministic splitter searches the latter half of each
window for the start of a Markdown heading, then a paragraph break, a line break and finally
whitespace. If none exists it hard-splits at the maximum without splitting a
UTF-16 surrogate pair. A heading boundary starts the next chunk with that heading when it fits. No
tokenizer or model-specific rule is used.

Chunks are exact substrings of normalized document content. Metadata `characterStart` is inclusive
and `characterEnd` exclusive, measured in UTF-16 code units in that normalized content. Overlap is
represented by intersecting ranges. `chunkIndex` starts at zero, `sourceType` records the document
type, and `sectionHeading` records the latest heading at chunk start when present. Fenced code
lines are not treated as headings. On `UPDATED_METADATA`, a changed document `sourceType` is
synchronized into every existing chunk without changing chunk IDs, content, hashes, indices or
other metadata. Title-only and URI-only changes leave chunks untouched. After each chunk, the next
start is normally `end - overlap`. It advances at least one code unit and never starts within a
surrogate pair. This guarantees progress and prevents an overlap-only final chunk.

## Persistence and idempotency

- `CREATED` — Save a new document and all chunks in one transaction.
- `UNCHANGED` — Content hash and document metadata match. Return existing ID and chunk count
  without touching timestamps or chunks.
- `UPDATED_METADATA` — Title, source type or source URI changed but content hash matches. Update
  the document without replacing chunks.
- `UPDATED` — Normalized content changed. Update document fields and hash, delete prior chunks,
  flush deletion, then insert and flush replacements in the same transaction. Failure rolls the
  transaction back.

The database unique constraint on `(knowledge_base_id, external_id)` is the final uniqueness guard.
Ingestion takes a fail-fast row lock on the base before checking document identity. REST upload
releases it before synchronous embedding. Internal ingestion alone creates chunks without
embeddings.

## Explicit incident association and knowledge base API

A KnowledgeBase normally owns documentation for one project or service.
`POST /api/v1/knowledge-bases` creates an empty base. `GET /api/v1/knowledge-bases/{id}` and paginated
`GET /api/v1/knowledge-bases` expose only base metadata. Keys are trimmed but must already be
lowercase machine-readable strings. Names are trimmed. Duplicate keys return a safe 409 response.
There is no public base update, delete, standalone embedding or retrieval endpoint. Public deletion
needs an authorization and audit policy.

Incident creation accepts a nullable `knowledgeBaseId`, and
`PATCH /api/v1/incidents/{id}/knowledge-base` explicitly assigns an existing base or clears the
association. The application does not infer a base from title or description. A no-op PATCH
preserves `updatedAt`. A real association change updates it. Flyway V5 adds a nullable indexed FK
with `ON DELETE SET NULL`: deleting a base through persistence deletes its documents and chunks but
preserves linked Incidents with a null FK. One base can serve many Incidents, while an Incident has
at most one base. This relation exists even when `RAG_ENABLED=false`. The association alone does
not invoke retrieval. Analysis uses retrieval only when RAG is enabled. See
[ADR-007](../adr/ADR-007-incident-knowledge-base-association.md).

For the storage design, see [ADR-004](../adr/ADR-004-rag-storage-foundation.md).

## Embedding orchestration

When RAG is disabled, the application skips embedding configuration and
credential checks for embeddings. Storage and ingestion remain available.
Spring AI embedding auto-configuration is disabled. The application creates
its own gateway when enabled. See [configuration](../configuration.md#embeddings)
for models, timeouts, batch limits and the independent chat provider.

REST upload suspends any caller transaction. After ingestion commits, it
processes only the uploaded document in the specified base at the saved
content hash. Older documents cannot consume its chunk budget. A fresh
aggregate checks that revision, the expected positive chunk count and
compatibility of every vector before reporting `READY`. A later write can
supersede that snapshot. Concurrent uploads can duplicate embedding work.

OpenAI explicitly sends `dimensions=768` in its embedding request and disables SDK retries. Ollama
uses Spring AI's `/api/embed` client with an ordered list of inputs in one batch request and a
transport-level connect/read timeout. Spring AI's Ollama implementation converts a missing
`prompt_eval_count` to zero. The adapter reports zero as unknown (`null`) rather than claiming
measured usage. The adapter validates response count, indices, finite values and dimensions, and
returns only safe errors. No live request occurs at startup and internal ingestion does not call
the gateway.

Flyway V3 adds nullable `vector(768)` plus provider, model, dimension and timestamp columns.
Database checks require the five fields to be all null or all non-null, with dimension 768.
Hibernate's official `hibernate-vector` module maps a defensively copied `float[]` using
`SqlTypes.VECTOR`. Metadata-only document updates preserve embeddings. Content changes replace
chunks without embeddings.

A stored embedding is compatible with the active `EmbeddingProfile` only when provider, model and
dimensions all match. Equal dimensionality alone is insufficient. The separate base-wide
`KnowledgeEmbeddingOrchestrator.embedKnowledgeBase(id)` application service selects at most the
configured run limit in deterministic document/index/ID order, reading one extra candidate to
report `limitReached`. It sends ordered DOCUMENT batches outside a database transaction. A separate
writer reloads each chunk, checks base, content hash and compatibility, then saves in its own short
transaction. Flyway V4 and Hibernate `@Version` prevent lost updates. A conflict skips only that
chunk. Per-chunk transactions cost additional round trips but isolate conflicts. Repeated runs skip
compatible chunks and gradually replace incompatible profiles. Later provider failure leaves
earlier batches committed, so the run can be restarted without clearing old vectors. No automatic
retry, scheduler or background job runs. Retrieval filters by the active profile. Each missing or
stale chunk requires a paid or local embedding generation. An empty base returns a successful
zero-count result with unknown token usage and never calls the provider. See
[ADR-005](../adr/ADR-005-embedding-foundation.md).

Embedding requests carry `DOCUMENT` or `QUERY` purpose. OpenAI `text-embedding-3-small` receives
unchanged text. Nomic's [model card](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5)
requires `search_document: ` and `search_query: ` task prefixes. The [Ollama model
page](https://ollama.com/library/nomic-embed-text) shows plain input examples and lists no
task-prefixing template. The current `/api/embed` adapter therefore adds the prefix explicitly.
Prefixes are applied only to provider input, leaving stored chunk content and content hash
unchanged. Verify this assumption if replacing the Ollama model or template.

## Exact vector retrieval

`KnowledgeRetrievalService.retrieve(request)` is an explicit application call, with no REST
endpoint or scheduled job. It validates a KnowledgeBase ID and query (maximum 10000 UTF-16 code
units), checks base existence, then checks whether the base contains any embeddings matching the
active provider, model and dimensions. An empty or wholly stale corpus returns an immutable empty
result without calling the provider. Otherwise the service embeds the query once with `QUERY`
purpose, validates the nonzero finite vector and active profile, and invokes a short read-only
database search. The provider call is outside any database transaction. Provider failures leave
database state unchanged. The service neither retries nor switches providers.

Hibernate Vector 7.4.5 registers `cosine_distance` for PostgreSQL as pgvector `<=>`. The HQL search
binds the query `float[]` as `StandardBasicTypes.VECTOR` and evaluates `1.0 - cosine_distance` as
similarity in PostgreSQL. It filters by KnowledgeBase ID and exact case-sensitive provider, model
and dimensions, then by similarity threshold, and orders by distance ascending and chunk ID
ascending before applying the result limit. Null and stale embeddings are excluded. Returned document and chunk
metadata are immutable. Content is untrusted source material and is not interpreted, fetched as a
URL, or treated as instructions. Only the selected chunks enter the chat context.

Analysis normally requests five matches. The embedding provider sets the
inclusive threshold (OpenAI 0.60, Ollama 0.70), independently of chat.
An internal request can override it. The [evaluation](../evaluation/rag-evaluation.md)
explains the provisional defaults. The service measures embedding and database
latency separately and returns total retrieval latency and nullable query token
usage. No HNSW or IVFFlat index is present. See [ADR-006](../adr/ADR-006-exact-rag-retrieval.md).

## Grounded incident analysis

The service reads the incident once. It builds the retrieval query from the title,
a newline and the description, clipping to 10,000 UTF-16 code units without
splitting a surrogate pair. The chat input retains the original incident fields.
The selector takes distinct whole chunks in rank order, up to five chunks and
6,000 UTF-16 content units by default. It skips a chunk that exceeds the remaining
budget and considers later chunks. Retrieved and provided counts can differ.

| `groundingStatus` | What happened before generation |
|---|---|
| `RAG_DISABLED` | Retrieval was disabled, regardless of association. |
| `NO_KNOWLEDGE_BASE` | Retrieval was enabled but the incident had no linked base. |
| `NO_RELEVANT_CONTEXT` | No compatible vectors existed, no match met the threshold, or no chunk fit. |
| `CONTEXT_PROVIDED` | The model received at least one selected source. |
| `RETRIEVAL_FAILED` | Query embedding or database retrieval failed, or the linked base disappeared. |

All five paths allow generation. Only `CONTEXT_PROVIDED` supplies source text.
The application labels selected chunks `S1`, `S2` and so on and sends them as
untrusted JSON in a separate user message. The model may cite none of them.
`grounded=true` requires at least one validated citation. It says nothing about
the accuracy of a claim or the trustworthiness of a document.

The [structured output policy](structured-incident-analysis.md#repair-and-result-metadata)
validates source IDs before resolving metadata. Repair uses the same context
without a second search. Chat failures still return 502 or 504. The application
reports retrieval and generation usage separately and stores neither the analysis
nor its citations. See [ADR-008](../adr/ADR-008-grounded-incident-analysis.md).
