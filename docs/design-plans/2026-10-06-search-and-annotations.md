# Global search, tags & stars, and the Annotations (Digest) index

Status: approved 2026-10-06; in progress. Checklist: C2c in [remaining steps](../remaining-steps.md).


## Context

Books are gaining lots of metadata (highlights, inline handwriting, sticky notes, recognized and
corrected transcriptions), but the user can only reach it per book via the in-reader Contents →
Annotations tab. Notebook search is folder-scoped on the shelf, there is no search spanning notes and
books, no full-text index, and no way to organize annotations. The user wants (2026-10-06):

- **Global search** across notebook handwriting/text and book annotations (not book full text in v1).
- A **Supernote-Digest-like index** on the books side. Decision: the "digest" is a *view over existing
  annotations* (no separate capture step), improving on Supernote's weaknesses (reliable jump-back,
  digests included in global search).
- **Tags/categories and stars**, synced, on annotations, notebook pages, **and whole notebooks/books**.
- **Export**: Markdown (with optional ZIP containing handwriting PNGs) and PDF (with handwriting).
- UI name: **Annotations** (shelf view and in-reader tab); exports are titled **Digest**.

Supernote reference (research): captures via bracket/select/lasso into a Digest app with Categories
and Sources tabs, sort, multi-select batch export/move/delete, exports sorted by page; global search
categories Handwriting/File/Keyword/Star. Weak spots: unclear jump-back, no backlinks, digests not in
global search.

## Key findings that shape the design

- `content_anchor` / `content_reference` (+ `_lifecycle`) are **synced end to end and unused**
  (`core/reader/.../ReferenceRepository.kt` is a "reserved storage API"). UB validation is loose for
  them (`internal/readercontract/validation.go:327-330`; references immutable, anchor `label` LWW).
  → Tags/stars need **no schema-hash change and no UB cutover**. (User chose this over new tables.)
- App uses **framework SQLite** (`FrameworkSQLiteOpenHelperFactory`, core/format `openAndroidDatabase`):
  FTS4 available on AOSP, FTS5 not guaranteed → FTS4 with runtime probe + LIKE fallback.
- `NotebookRepository.search()` is already library-wide; only the shelf path is folder-scoped.
- `ReaderAnnotationBrowser.page()` projects every annotation per page — fine per book, too slow
  across all books → a derived index is required.
- Jump-to-annotation lives in a JS closure (`shared-reader.js` ~178); `forestReadLibraryOpen` can only
  open the Annotations tab. `NotebookExportSession` + `LibraryActivityRead.presentExport` already run the
  SAF `CREATE_DOCUMENT` flow. Any `alexandria://` host reaches `routeDeepLink` (no manifest change).

## Design

### D1. Tags & stars on `content_anchor` / `content_reference` (core:reader `ReaderCollections.kt`)
Deterministic ids so offline devices converge (`compositeId(...)`):
| Row | Table | id | Content |
|---|---|---|---|
| Tag | content_anchor | `("alexandria-tag-v1", fold(name))` (fresh ULID on rename collision) | `selector_json={"version":1,"type":"alexandria.tag"}`, `label`=display name (rename = LWW) |
| Starred | content_anchor | `("alexandria-collection-v1","starred")` | `{"type":"alexandria.collection","key":"starred"}` |
| Target | content_anchor | `("alexandria-target-v1", kind, id)` | `{"type":"alexandria.target","kind":…,"id":…}`; kinds `reader_annotation`, `notebook_page`, `notebook`, `reader_book` |
| Membership | content_reference | `("alexandria-membership-v1", target, tagOrStar)` | `source=target`, `target=tag/star`, `label="alexandria.member"` |
| Toggle | content_reference_lifecycle | same id | `deleted` 0/1 (LWW by HLC) |
| Tag delete | content_anchor_lifecycle | tag id | `deleted=1` + tombstone memberships in ≤256-row commands |

API (`ReaderStorage.collections`, command ids like the other repositories): `listTags`, `createTag`,
`renameTag`, `deleteTag`, `setMember(command,target,tag,on)`, `setStarred`, `membershipsFor(targets≤64)`,
`targets(tagOrStar, after, limit)`. App wrappers in `ReaderLibraryAccess`. Namespacing by `alexandria.*`
type/label keeps the tables free for future backlinks.

### D2. Search index (core:format `search/`, local-only, rebuildable)
- Separate file `noBackupFilesDir/search/<libraryIdentity>-v1.db` (no library migration, not in
  backups; restore → new identity → fresh index). Written over Rhizome `SqliteHandle` so JVM tests run
  on JDBC (xerial has FTS4).
- Tables: `doc(key UNIQUE, kind, item_id, container_id, container_title, location_label, order_key,
  created_at, signature, display_text, quote, starred, live)`, `doc_tag(rowid, tag_id)`,
  `doc_fts USING fts4(title, body, quote, tokenize=unicode61 "remove_diacritics=1", prefix="2,3")`, `meta`.
- `SearchIndexStore.open` probes FTS4; else `meta.mode='like'` using `LikeEscape`. Text folded with a
  shared `TextFold` (moved from `ReaderAnnotationBrowser`'s fold).
- Docs: `notebook:<id>` (name + its tags), `page:<id>` (text boxes + client/server OCR), `book:<id>`
  (title + tags, for filters/labels), `annotation:<id>` (correction else ready client recognition +
  anchor quote; container = book title; order key = reading order).
- Extractors: `NotebookRepository.searchDocuments(afterKey,limit)` (new `.sq` queries) and core:reader
  `ReaderSearchDocuments.page(after,limit)` reusing latest-anchor SQL via an extracted pure
  `ReaderReadingOrder.cursor()`.
- Signature per doc = hash of contributing rows' `rhizome_row_meta (op_ts, op_seq, site)`.
- `SearchIndexer` (app:notes): NotebookStore lazy service under `lifecycleLock`, paused/resumed with
  reader work; reads on the store executor in bounded batches, writes on its own thread.
  Invalidation keys from NotebookStore write wrappers, reader commands (corrections, recognition
  publish, delete/restore, collections), and sync apply paths (`acceptMixedResponse` ops → table/pk →
  keys). Safety net: debounced bounded reconcile sweep after open/sync (idle only, never during pen
  work), version-bump rebuild, and a **Rebuild Search Index** row in Settings → Device And Diagnostics.
- Query: every term `term*`, filters (kind, tag, starred, container), rank from `matchinfo('pcx')`
  (title > quote > body, tiebreak recency), keyset pages of 20; hydrate visible rows only from live
  tables (drop stale), snippets via `SnippetExtractor`.

### D3. Global Search (native Views)
- Search icon in `LibraryChromeView` → `GlobalSearchView` full-screen overlay over `SharedLibraryView`
  in `LibraryActivityRead`. Shelf search status gains **Search Everywhere** (carries the query).
- Query field; filter menus: Kind (All / Notes / Annotations / Highlights), Tag, Starred, Book.
  300 ms debounce, ≥2 chars, explicit **More** (no infinite scroll), status "Indexing…", sync never
  reorders visible results (shows **Refresh**).
- Rows: `PageResultRow` (thumbnail via existing preview loaders, notebook · Page N, bold snippet,
  star/tags); `AnnotationResultRow` (ink slice or quote, transcription snippet, book · chapter).
- Navigation: extracted `LibraryActivityRead.openNotebookPage(nb,pg)`; annotations via
  `ReaderHostView.openFromLibrary(book, annotation=id)` → `forestReadLibraryOpen(book,{annotation})`
  using a hoisted `navigateToAnnotation`. New deep link `alexandria://book/{digest}/annotation/{id}`
  (`ForestNoteLink.annotation()/parseAnnotation()`, routed in `routeDeepLink`).

### D4. Annotations index ("Digest")
- **Cross-book (native)**: Books shelf view menu gains **Annotations** (beside Books / Trash) →
  `DigestView` in `bookHost`. Group: By Book (reading order, chapter headings) / By Tag (incl.
  Untagged) / Starred / Recent; kind filter shared with search. Source = index `doc` rows, hydrated
  per visible page.
- Entry: quote, ink preview (width-fit slice via `ReaderAnnotationPresentation.geometry` +
  `InkWorkerGeometry.render`, capped ~240dp with **Show More**), transcription (Needs Review / Not Yet
  Recognized states), tag chips, star, date, book · location. Actions: Star, Tag (picker + New Tag),
  Go To Annotation, Correct Text (via reader). Selection mode: Export, Tag, Star. **Manage Tags**
  (rename/delete).
- **Per book (JS)**: upgrade Contents → Annotations tab (`shared-annotation-browser.js`): star toggle,
  tag chips, Tag/Starred filters, Export. Bridge actions `annotationCollections`, `setAnnotationStar`,
  `setAnnotationTags`, `listTags`, `exportDigest`; `ReaderAnnotationBrowser.page` gains `tag`/`starred`.
  Star/tag writes in the reader respect iReader pen-rest gating.
- Chapter labels: local `outline_cache(book_id, version, json)` in the index DB, filled by JS
  `rpc('bookOutline')` (book.toc → section indexes) when a book opens; fallback "Section N"/"Page N".
- Notebook/book-level tags: tag/star actions in notebook card ⋯ and book row ⋯ menus; pages via
  PagesView/writer menu.

### D5. Export (Digest)
- Generalize `NotebookExportSession` → `PreparedExportSession(start(job))`; `NotebookExporter` and new
  `DigestExporter` plug in; `presentExport`/SAF launcher unchanged; in-reader Export uses the same host.
- **Markdown** (`.md`): `# Digest: {Book}` (or filter description), meta line, `## Book` → `### Chapter`
  → `> quote`, transcription, `Tags: #a #b · Starred · date`, `[Open in Alexandria](alexandria://…)`;
  reading order. **ZIP option** (`.zip`): same Markdown + `images/<annotation>.png` handwriting, linked
  with `![](images/…)`.
- **PDF** (`DigestPdfRenderer`): `PdfDocument` A4, `StaticLayout` text, ink via geometry/render at
  content width, tall notes split by slices, paginated by measured height; link printed as text
  (PdfDocument has no link annotations).
- Gather on the store thread in bounded batches, render on IO; pure `DigestLayoutPolicy` + Markdown
  builder unit-tested.

## Phases (each a commit-sized slice that leaves the app working)

0. **Refactors, no behavior change**: `TextFold`, `ReaderReadingOrder.cursor`, `PreparedExportSession`,
   hoisted JS `navigateToAnnotation`, `openNotebookPage`.
1. **`ReaderCollections`** (core:reader) + app wrappers. Tests: convergence of two actors, untag/retag
   LWW, tag delete tombstones, sync ingress, rename collision; contract vectors; Stage 2 run
   (`run.mjs` hashed sources :274 and per-suite list :443).
2. **In-reader stars/tags/filters** (bridge, browser params, JS UI, strings). Playwright + unit tests.
3. **`SearchIndexStore`** (FTS4/LIKE, query builder, ranking, paging). JDBC JVM tests incl. fallback
   and escaping; qualification test recording FTS mode per device (Boox, Ocean, Viwoods, Go 6 II).
4. **Extractors + `SearchIndexer` + invalidation + reconcile + Settings rebuild**. Unit tests
   (`ReaderSearchDocumentsTest`, pure `SearchInvalidationLogic`, reconcile).
5. **Global Search overlay + annotation deep link + `openFromLibrary(annotation=)`**. Unit tests,
   Playwright for `forestReadLibraryOpen({annotation})`, qualification test (search → page; search →
   book at annotation).
6. **`DigestView` + outline cache + Manage Tags + notebook/book-level tag actions**. Unit tests for
   grouping/sorting; device pass incl. Go 6 II small screen.
7. **Markdown / ZIP / PDF export**. Golden Markdown tests, ZIP layout test, PDF pagination policy test,
   SAF export on device.
8. **Page stars/tags in writer/PagesView**; docs (CLAUDE.md files, `current-state.md`,
   `remaining-steps.md` new checklist section, dated design note `docs/design-plans/2026-10-06-search-and-annotations.md`).

UltraBridge track (sibling repo, its own commits): U1 contract vectors + harness floor for the new
row shapes (no production coupling); U2 optional tag/star chips on the web Books pages
(`alexandria-naming-and-books`); U3 later: server-side search over tags.

## Critical files
- `core/reader/.../ReferenceRepository.kt` → `ReaderCollections.kt`; `ReaderStorage`, `ReaderRecords.kt`
- `core/format/.../Search.kt` (+ new `search/` package), `NotebookRepository.kt`, `notebook.sq`
- `app/notes/.../NotebookStore.kt` (indexer, hooks, export session), `ReaderLibraryAccess.kt`,
  `ReaderAnnotationBrowser.kt`, `ReaderHostView.kt`, `LibraryActivityRead.kt`, `LibraryChromeView.kt`,
  `SharedLibraryView.kt`, `NotebookExportSession.kt`, `caldav/ForestNoteLink.kt`, `SharedSettingsView.kt`
- `app/readerlab/.../shared-reader.js`, `shared-annotation-browser.js`; string resources
- `docs/test-plans/forestread-stage-2/run.mjs`; UB `internal/readercontract/*` vectors (test only)

## Verification
- JVM: `./gradlew :app:notes:testDebugUnitTest :core:format:testDebugUnitTest :core:ink:testDebugUnitTest`;
  core:reader standalone tests (via Stage 2 harness); readerlab `npm test`.
- Stage 2 harness (`node docs/test-plans/forestread-stage-2/run.mjs`) after P1 and P4: Kotlin/Go parity
  for collection rows, exact suite counts updated.
- Device (Ocean first, then Boox/Viwoods/Go 6 II): two-device tag/star convergence through a disposable
  shared-mode `assetlab`; global search → open page / open book at annotation; Annotations view
  grouping & paging on e-ink; export Markdown/ZIP/PDF via SAF and open the files; iReader pen-rest
  gating unaffected by star/tag writes.
- Report separately: source, automated tests, installed artifact, screenshots, human pen observations.

## Risks / notes
- `content_reference` was reserved for backlinks; `alexandria.*` namespacing keeps them separable.
- Vendor ROM without FTS4/unicode61 → LIKE fallback (weaker CJK tokenization).
- Index staleness/reconcile cost on large libraries → bounded, idle-only sweeps + manual rebuild.
- PDF export cannot carry hyperlinks; chapter labels missing for books never opened on the device.
- Fullscreen-on-every-device (bookmarked) resumes after this.

## Implementation notes (2026-10-06)

- **Invalidation uses library triggers, not per-write-path hooks.** `core:format` `SearchInvalidation`
  installs local-only triggers (prefix `alexandria_search_`) on the text-bearing writer and reader tables.
  They mark index keys in a local-only `search_dirty` queue in the library file. This catches local commands,
  Rhizome sync applies and restores alike, so the planned reconcile sweep is unnecessary. Triggers watch
  only indexed columns (no ink, `stale_at` or `modified_at`). Bodies use delete-then-insert, because inside a
  trigger the outer statement's conflict policy overrides `OR REPLACE`; the sync-ingress test caught this.
  Installation runs after the reader attach commits and is non-fatal. Nothing here is in a sync registry.
  Old builds would keep marking a queue nobody drains, which is harmless.
- **Tag ids retire on delete.** A re-created tag name takes the next deterministic generation id
  (`("alexandria-tag-v1", fold(name), n)`), so late memberships to the deleted tag never resurface.
  Devices with the same history still converge.
- Document signatures are content hashes, since no reconcile sweep compares them yet.
- **Scoped down for v1 (user agreed 2026-10-06):** Global Search rows are text only, with no page
  thumbnails or ink slices; the Annotations view shows the ink. The Annotations view groups By Book or
  Recent, with tag, Untagged and Starred as filters rather than a By Tag grouping.
- **Chapter names:** after a book renders, the reader resolves its TOC to `(section, title)` starts and
  sends them over the `bookOutline` bridge action. They are cached in the index file's `outline` table
  (schema v2), and the book's annotations are relabelled by the nearest preceding chapter. A book never
  opened on this device keeps "Section N". PDF annotations always read "Page N".
- **One search (2026-10-06, user request):** the Notebooks and Books shelves no longer have their own
  search rows. The header magnifier opens Search Everywhere scoped to where you are: inside a folder it
  starts at In: This Folder (also This Folder and Subfolders, or Everywhere); otherwise it starts
  Everywhere, or Books & Annotations on the Books shelf. Source (All Content / Typed Text / Handwriting)
  replaces the old shelf scope menu. Show on Shelf puts every match on a shelf for selection and bulk
  actions. Trash is not searchable. Index schema v3 adds folder documents, each item's folder (walked
  recursively for subfolders), and recognized handwriting as its own FTS column.
