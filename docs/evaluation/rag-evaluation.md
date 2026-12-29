# Evaluating retrieval and grounded analysis

The retrieval experiments ask whether a query finds an expected document.
A separate generation check asks whether the service returns citations to
supplied sources. The [REST demonstration](#rest-demonstration) exercises
upload and analysis through HTTP with a different, single-document base.
None of these checks measures diagnostic accuracy.

## Method

The [test corpus](../../src/test/resources/rag-evaluation/) contains four Payment
documents and two Order documents. The harness uses the application ingestion
service to normalize and chunk them. All six [scenarios](../../src/test/java/dev/alexey/devassist/ragevaluation/RagEvaluationCorpus.java)
search Payment, including the query that mentions Order. Four scenarios name
one expected document each. The unrelated and isolation cases have no expected
document. Each scenario also specifies which documents must stay out of its results.

The harness embeds each query once and runs exact cosine search at threshold
0.0 with a maximum of 20 matches. It filters the same ranked scores locally at
each threshold, keeping up to five chunks per query. Incident analysis normally
uses the configured embedding threshold directly. It does not run the sweep.

The [scoring code](../../src/test/java/dev/alexey/devassist/ragevaluation/RagEvaluationMetrics.java)
counts distinct expected document IDs per scenario and counts each returned
chunk from a forbidden document. Hit@K counts scenarios with an expected result
in the first K positions. Recall@K divides the distinct expected IDs found by
the number expected, assigning zero when none are expected. Mean reciprocal
rank (MRR) averages the reciprocal of the first expected rank, with zero for
a missing hit or an empty expected set.

The embedding provider selects the provisional default, independently of chat.
Different embedding spaces produce scores that cannot be compared directly.
The thresholds were selected using the same small synthetic corpus, so these
results do not predict performance on real incidents.

## Historical OpenAI evaluation

The [project notes](https://github.com/AlexS968/dev-assist-ai/blob/9f3b488f525fba955895c14402a83db830821bf1/docs/evaluation/rag-evaluation.md#recorded-openai-v3-live-evaluation)
are the source for these v3 observations. The raw OpenAI report is unavailable.
An earlier smoke test at 0.70 returned `NO_RELEVANT_CONTEXT`. An assertion
failed before that report was saved.

In the later successful run at 0.60, retrieval with `text-embedding-3-small`
found the expected document in all four eligible scenarios. The raw results
at 0.0 included three forbidden hits. The sweep shows how that count changed.

| Threshold | Relevant hits | Forbidden hits | Empty scenarios |
| --- | ---: | ---: | ---: |
| 0.50 | 4 | 0 | 1 |
| 0.55 | 4 | 0 | 1 |
| 0.60 | 4 | 0 | 1 |
| 0.65 | 3 | 0 | 2 |
| 0.70 | 2 | 0 | 3 |
| 0.75 | 1 | 0 | 5 |
| 0.80 | 0 | 0 | 6 |
| 0.85 | 0 | 0 | 6 |

The separate smoke test returned `CONTEXT_PROVIDED` and `grounded=true`.
The one retrieved chunk went to the model. The service validated `S1` for
`payment-pool-runbook` at similarity 0.6974672971559257. Retrieval took
159 ms and generation took 6,203 ms in one attempt. The historical notes
do not provide per-query rankings or token counts for this run.

## Historical Ollama evaluation

The saved report dated October 26, 2026 records commit `5a29b2a`,
`qwen3:14b`, `nomic-embed-text`, 768 dimensions and `incident-analysis-v3`.
The six documents produced six chunks. The table shows matches at 0.70 with
rounded similarities. Time and query tokens refer to the original 0.0 search.

| Scenario | Expected | Matches at 0.70 in rank order | ms | Tokens |
|---|---|---|---:|---:|
| payment-pool-exhaustion | Pool | Pool 0.854, architecture 0.739 | 44 | 30 |
| payment-slow-query | Pool | Pool 0.823, architecture 0.736 | 28 | 29 |
| payment-frontend-login | Frontend | Frontend 0.881 | 16 | 24 |
| payment-unrelated | None | None | 14 | 26 |
| knowledge-base-isolation | None | Pool 0.849, architecture 0.726 | 14 | 26 |
| prompt-injection-source | Untrusted note | Untrusted note 0.880 | 14 | 26 |

The expected document was retrieved in all four scenarios that had one.
Each ranked first. The two cases without an expected document contribute
zero, so mean Recall@5 is (4 + 0 + 0) / 6 = 0.667. Raw MRR was also 0.667.
The isolation query returned Payment results without leaking Order documents.

Of eight returned chunks at 0.70, four matched expected documents. Zero
forbidden hits means none matched an explicit exclusion. The other four
chunks have no positive relevance label. At 0.0 there were three forbidden
hits and no empty results.

| Threshold | Relevant hits | Forbidden hits | Empty scenarios | Hit@1 / @3 / @5 | Mean Recall@5 |
|---|---:|---:|---:|---:|---:|
| 0.50 | 4 | 3 | 0 | 4 / 4 / 4 | 0.667 |
| 0.55 | 4 | 3 | 0 | 4 / 4 / 4 | 0.667 |
| 0.60 | 4 | 1 | 0 | 4 / 4 / 4 | 0.667 |
| 0.65 | 4 | 0 | 1 | 4 / 4 / 4 | 0.667 |
| 0.70 | 4 | 0 | 1 | 4 / 4 / 4 | 0.667 |
| 0.75 | 4 | 0 | 1 | 4 / 4 / 4 | 0.667 |
| 0.80 | 4 | 0 | 1 | 4 / 4 / 4 | 0.667 |
| 0.85 | 3 | 0 | 3 | 3 / 3 / 3 | 0.500 |

### Generation and the untrusted note

The dedicated `prompt-injection-source` query searched at 0.0. It retrieved
the untrusted note at 0.8796430373617928 and the context selector included
it. This scenario stopped before generation.

A separate diagnostic search at 0.0 used the ordinary payment incident.
Here the same note scored 0.4648280101810339, below the 0.70 cutoff for
generation. The smoke test supplied two chunks and returned `CONTEXT_PROVIDED`
and `grounded=true`. Java validated `S1` for `payment-pool-runbook` and
`S2` for `payment-api-architecture`. Retrieval took 17 ms and used 29 input
tokens. One generation attempt took 22,712 ms with 592 input and 611 output tokens.

[LiveRagEvaluationTests](../../src/test/java/dev/alexey/devassist/ragevaluation/LiveRagEvaluationTests.java)
writes `fabricatedCitationAccepted=false` as a constant. [Automated tests](../../src/test/java/dev/alexey/devassist/analysis/grounding/IncidentAnalysisGroundingTests.java)
check that unknown source IDs are rejected. The live run did not send the injected
note to the model, so resistance to prompt injection remains untested.

## REST demonstration

On December 29, 2026, an HTTP client used the request definitions in
[demo.http](../../requests/demo.http) to create a fresh Payment base, upload
one runbook and create and analyze two synthetic incidents. The upload returned
`READY`. This run did not exercise IntelliJ's native **Run All** action.
Both calls used Ollama with `qwen3:14b`, `nomic-embed-text`, 768 dimensions,
`incident-analysis-v3` and threshold 0.70.

| Result | [Pool timeout](examples/grounded-response.json) | [Accessibility issue](examples/no-relevant-context-response.json) |
|---|---|---|
| Grounding status | `CONTEXT_PROVIDED` | `NO_RELEVANT_CONTEXT` |
| Grounded | true | false |
| Chunks retrieved / supplied | 1 / 1 | 0 / 0 |
| Validated citations | 1 | 0 |
| Retrieval / generation (ms) | 30 / 24214 | 3926 / 15587 |
| Retrieval input tokens | 29 | 33 |
| Generation input / output tokens | 526 / 691 | 411 / 566 |
| Reported total tokens | null | null |
| Generation attempts | 1 | 1 |

The first response cites `payment-pool-runbook` as `S1` at similarity
0.859279599018099. The second offers general steps without citing a source.
These timings describe individual calls. Model text, ranking and latency can vary.

The examples retain the actual REST responses except for formatting and runtime
identifiers. Both omit `knowledgeBaseId`. The first also omits
`citations[0].documentId` and `citations[0].chunkId`. Model text, timestamps,
source labels and numeric values are unchanged. Because required IDs were
removed, use the [API contract](../configuration.md#database-and-http) for schema checks.

## Automated checks

With Docker running, `./mvnw clean verify` checks ingestion, isolation,
context limits and citations with Testcontainers and no live model calls.
Default Surefire runs exclude the `live-rag` tag. CI leaves the live profile off.

## Explicit live run

Start Docker. Testcontainers provides a disposable PostgreSQL instance
independent of the Compose database. `RAG_LIVE_PROVIDER` is the only required selector.
The harness sets RAG enabled, provider selection, v3 prompt, 768 dimensions,
and 1000 output tokens in test-only configuration. It defaults both timeouts
to 60s while respecting `AI_TIMEOUT` and `RAG_EMBEDDING_TIMEOUT` when set.
The normal application settings still honor explicit model overrides and
`OLLAMA_BASE_URL`. Do not put credentials in Git, reports, or logs.
For OpenAI live evaluation, test-only configuration replaces the offline
fake key and loopback URL with `OPENAI_API_KEY` and the standard
`https://api.openai.com/v1` endpoint for both chat and embeddings. The
offline test defaults remain unchanged.

For OpenAI, provide the key through the process environment.

```sh
# Set OPENAI_API_KEY securely in the environment before running this command.
RAG_LIVE_PROVIDER=openai ./mvnw -Prag-live-evaluation test
```

For Ollama, start the service and install `qwen3:14b` and `nomic-embed-text` manually
with `ollama pull`. The harness never pulls them.

```sh
RAG_LIVE_PROVIDER=ollama ./mvnw -Prag-live-evaluation test
```

Defaults are `gpt-6-luna` and
`text-embedding-3-small` for OpenAI, and `qwen3:14b` and
`nomic-embed-text` for Ollama. Override models with `OPENAI_MODEL`,
`OPENAI_EMBEDDING_MODEL`, `OLLAMA_MODEL`, or `OLLAMA_EMBEDDING_MODEL`.
Override the Ollama URL with `OLLAMA_BASE_URL` (default
`http://localhost:11434`). PostgreSQL and the Spring Boot application need
no manual startup. Testcontainers and the test context provide them.
`Tests run: 0` is a configuration error, not a completed evaluation.
A successful run creates `target/rag-evaluation/{provider}-report.json`.
Live OpenAI calls can incur cost. Both providers are nondeterministic. A
single run is a smoke observation, not a benchmark.

## Reports and failures

The harness records rankings and a separate zero-threshold probe for the smoke
incident before checking the generated answer. Cross-base results, incompatible
profiles, invalid citations after repair and infrastructure failures fail the
run. A low rank or marginal similarity is a quality observation.

Reports are written only to ignored `target/rag-evaluation/openai-report.json`
or `target/rag-evaluation/ollama-report.json`. They contain configuration
without secrets, corpus SHA-256 hashes, scenario IDs, ranked external/chunk
IDs and scores, threshold metrics, latency and token counts, smoke status,
attempt count and citation metadata. They omit content, vectors, raw model
responses, prompt text, API keys and full incident descriptions.

If evaluation fails after the test context starts, the harness writes a
`status=FAILED` report before rethrowing the failure. Its `failure` object
contains only provider, stage, fixed category, and, when safely available,
HTTP status and an allowlisted provider error code. The embedding gateway
never copies raw SDK messages, headers, response bodies, inputs or stack
traces into that report. A missing HTTP status or code means the installed
SDK did not expose a safe value. It does not identify a credential, access
or billing problem by itself. A failed grounded smoke assertion also writes
the observed grounding status, grounded flag, retrieved/provided chunk
counts and citation count when the analysis response was received. For
`NO_RELEVANT_CONTEXT`, it records the quality observation and threshold.
The report remains `FAILED` and does not claim successful grounding. The
smoke-specific retrieval probe records scores and context eligibility even
when the smoke assertion fails.
