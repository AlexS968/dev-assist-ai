# ADR-009 — REST document ingestion and document-scoped embedding

Status — Accepted

## Context

A local engineer needs to demonstrate grounded incident analysis from an empty
KnowledgeBase using only REST. A base-wide embedding run can spend the entire
chunk budget on older documents. Keeping a transaction open during inference
would hold database resources and couple ingestion to provider availability.

## Decision

Use the existing transactional ingestion service from a synchronous upload
service that suspends any caller transaction. Lock the parent KnowledgeBase
with PostgreSQL `FOR NO KEY UPDATE NOWAIT` before looking up the external ID.
This covers first creation as well as replacement. Different bases can proceed
independently. Contention or an optimistic ingestion conflict returns 409.
The lock ends when ingestion commits or rolls back.

After commit, skip embedding if RAG is disabled. Otherwise run the existing
batch processor once for the base, document and normalized content hash.
Provider calls run outside transactions. Each successful chunk write commits
independently. A provider failure leaves the document and earlier writes intact.
An identical upload resumes missing or incompatible work within the run limit.

One fresh aggregate checks the same base, document and hash, a positive expected
chunk count and compatibility of every vector with the active provider, model
and dimensions. Only this snapshot permits `READY`. Missing chunks, changed
content or outstanding work yield `PARTIAL`.

## Consequences

Overlapping ingestions for unrelated documents in one base can conflict.
Overlapping embedding runs can duplicate provider work. Optimistic chunk writes
protect persisted state. A later upload can supersede a verified snapshot.
Check the current source before retrying an older revision.

The client waits for all selected batches and per-chunk writes. Large uploads
may need several requests. There is no background worker or automatic retry.
This unauthenticated endpoint is for trusted local demonstrations only.
Internet exposure would require access controls, resource limits and a policy
for transferring document content to providers. Those decisions are deferred.
