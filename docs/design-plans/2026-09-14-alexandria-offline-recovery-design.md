# D79 — Offline recovery access and editable copies (superseded)

**Superseded by explicit user direction on 2026-09-16:** use ordinary whole-database
backup and confirmed destructive replacement, not recovered copies or a recovery wizard.
See [the simplified contract](2026-09-16-alexandria-simple-backup-restore.md). The proposal
below is historical context, not approved work or the next implementation plan.

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md), after
[D78 recovery/enrollment qualification](2026-09-14-alexandria-activation-enrollment.md).

## Remaining problem

D77/D78 preserve historical content and safely replace replica identity, but the fresh
library receives only what the Server has. Without Server access it is empty. Archive
counts and hashes establish preservation, not usable offline access to the author's
writing. A synced backup can also contain content newer than a restored Server snapshot;
an empty historical outbox therefore does not prove that everything is recoverable by pull.

The approved D21 policy deliberately leaves historical unsynced work **preserved, not
reconciled**. Making that content editable is a new policy boundary, not permission to
copy journals, restamp received rows or relabel historical annotation sessions.

## Recommended staged design

### A. Browse without activating

Offer Browse Preserved Copy alongside the existing inspection action. Enter an opaque
full-page recovery library, with a persistent Read-Only Recovery Copy label and explicit
return to the current library. Reuse the shared Library/Reader/Writer presentation where
possible, but supply a separate read-only data interface: never construct NotebookStore,
an OpenHelper, a sync adapter or recognition/editing workers over an archive.

Pin the canonical allowed archive path and its verified hash. A read-only owner on a
background queue supplies bounded notebook/page/book/annotation listings and immutable
page snapshots. Decoder/projection reuse must stay pure; no cache rebuild may write into
the archive. Recovery preview caches, if needed, live in a separate disposable directory.
Typography and navigation are view-local. Incomplete EPUB/MOBI bytes are labeled unavailable;
the viewer cannot borrow the historical credential or silently fetch their missing chunks.
Unknown schema/corruption preserves the original and refuses the unsupported view.

First useful slice: list notebooks and preview/export writer pages using their original
geometry and portable brushes. Next: complete book reading and annotation inspection.
Existing export interfaces currently depend on an active repository; they need a narrow
snapshot-provider seam, not an archive opened as a live library. Audit derived reader
projection availability before promising that every archive can display every annotation.

### B. Explicit editable copies — requires approval

Recommended default: Recover As A Copy, not overwrite or automatic in-place merge.
The author selects material and sees a preview of new copies, with source date and
potential duplicate warning. A clearly labeled recovery folder groups restored notebooks.
The current library and its newer documents remain untouched. This works in an ordinary
local-only library; enabling sync later queues these deliberate new creations normally.

Create new content identities and an old-to-new mapping for notebook/page/stroke/text and
annotation objects. Preserve original page geometry, brush identity/dynamics and appearance.
Remap internal references only when both endpoints were copied; retain explicit unresolved
source provenance otherwise. Do not silently retarget links into newer live documents.
Book originals retain their content digest, and verified complete bytes can be deduplicated;
deduplicating bytes is not permission to overwrite book titles, annotation state or deletions.

Reader annotations need special care: copy the visible resolved result into explicitly new
annotations/contributions rather than reuse old session identities. Keep original provenance
in a local recovery receipt, not as false wire authorship. Recognition can be recomputed
later for copied ink; do not give stale alternatives the appearance of verified current text.

The command must be explicit, reviewable and retry-safe. Pin source/hash and destination
identity, reserve deterministic output IDs in a local receipt, stage verified bytes, and
publish each declared recovery unit transactionally through the destination's sole owner.
Define whether the unit is a notebook or selected pages before implementing large imports;
partial work must be labeled, resumable and never published twice after a lost reply.
Never replay rhizome_outbox, alter old HLCs, resume old edit sessions, or delete the archives.

### C. Merge remains deferred

In-place restoration would have to distinguish newer edits, intentional deletions, concurrent
sessions, old recognition and reference targets. One human author does not remove these
multi-replica ambiguities. It needs a separate compare/review policy and qualification, not
a later flag on the copy importer.

## Acceptance gates before enabling each slice

- No archive bytes or sidecars change after browse, export, restart, cancellation or errors.
- Offline access works with no private enrollment credentials or network connection.
- No main-thread SQLite/hash/asset reads; bounded pagination and cancel-safe owner shutdown.
- No touch/stylus action in the read-only viewer creates ink, selection edits or recognition.
- Equal appearance/geometry across devices, including large creator pages without distortion.
- If copy restoration is approved: source and live newer material remain unchanged; retries
  after process loss yield one set of copies; only explicit new creations enter the journal.
- Missing bytes, unsupported schema, low disk, failed publication, unresolved references and
  incomplete reader projections are honest visible outcomes, never silent data loss.
- Sync a recovered copy to another replica and verify its new identities/content while the
  original historical operation stream remains absent from the Server.

## Decision needed

Is **clearly labeled recovered copies, leaving existing documents untouched**, the desired
initial editable-recovery behavior? This is the recommended safe default. It can duplicate
content already present on the Server, so it must be a deliberate selection, not an automatic
part of backup import or fresh-replica activation. No editable restoration is implemented
or authorized by this proposal; the read-only-first direction follows D21's approved policy.
