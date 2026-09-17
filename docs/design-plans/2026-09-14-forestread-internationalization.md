# Shared UI internationalization groundwork

Requested during D57/D58 integration. Return hook:
[larger integration review, item 3](2026-09-12-forestread-progress-review.md).

Start at an opportune integration checkpoint, preferably as shared Settings and the
writer Penu are extracted. This is queued work, not a claim of current localization
coverage, and does not require choosing additional languages now.

## Direction

- Move user-visible native UI literals into Android string resources. Domain-organized
  files under `res/values/` are all part of the same Android resource system; use stable,
  descriptive keys and standard locale variants rather than a custom native loader.
- Inventory the reader HTML/JavaScript chrome too. Design a generated or injected
  resource dictionary so it follows the selected application locale without manually
  maintained duplicate English copies. Validate the build/runtime boundary before
  choosing the exact bridge; do not replace native Android resources with ad hoc JSON.
- Include dialogs, accessibility descriptions, menus, status/error messages, empty
  states and search hints. Use plurals, named/positional formatting appropriate to
  each runtime, and locale-aware numbers/dates; avoid assembled English sentences.
- Establish shared terminology and context for translators. Reuse a key only when its
  meaning is genuinely identical, not merely because the English text happens to match.
- Keep protocol identifiers, enum names, command names, database values and document/user
  text untouched. Translate presentation, never the storage/sync contract.
- Exercise pseudo-locales, expanded text, RTL layout, three-line titles and narrow
  e-ink hosts. Include content descriptions and physical tap targets; scaling text down
  to conceal clipping is not the acceptance criterion.
- Migrate incrementally by surface, with checks preventing new hard-coded chrome from
  creeping back in. Existing resource-backed D53–D58 controls provide a starting point.

Actual language packs and a language-picker policy can follow the extraction; neither
is implicitly required by this request. Production activation, PDF and document text
translation are separate work.

## Started

- D60: native writer Penu labels and accessibility text in `penu.xml`.
- [D61](2026-09-14-forestread-settings-resources.md): existing Settings layout and dynamic
  presentation in `settings.xml`, with plural/format tests and incremental source guards.
- 2026-09-17: shared reader chrome now uses `reader_chrome.xml` as its authored
  Android source. The build generates the browser fallback and native key manifest;
  there is no separately maintained JavaScript English dictionary.
  Native Penu category/pen-name resources alias the same labels, so Reader and Writer
  do not require duplicate translations for identical drawing tools.
- `ReaderLocaleResources` resolves that whitelist with the current Android resource
  configuration on the existing off-main message worker. The secure origin/main-frame
  message listener is unchanged. No legacy JavaScript interface or file/network
  capability was added. Native plural forms are requested with representative integer
  counts for the actual locale, then selected/formatted by the reader's locale rules.
- Buttons, accessibility text, settings, Penu categories, annotation search/counts,
  chapter/progress labels, image-zoom labels and reader status/errors are extracted.
  Substitution uses text/attribute assignment, never translated HTML. Publication text,
  book direction, stored tool names, numeric input values and wire IDs stay unchanged.
- Remaining MainActivity dialogs, selection actions, export/delete plurals, storage
  prompts and inherited writer XML layouts are resource-backed. Display numbers use
  the resource locale; model language names use locale display names instead of an
  English-only switch. Editable measurements and persisted filenames remain canonical.
- Qualification builds now include Android pseudo-locales. Host extraction guards,
  generated-catalog parity, hostile interpolation, singular/plural and locale-number
  tests pass. Browser expanded-text/RTL checks exercise 360px Contents, Settings and
  Penu layouts without changing the book or its viewport. The isolated Android
  resource/pseudo-locale instrumentation test is built; **device execution is queued
  for the later physical-device pass**, not claimed from the browser simulation.

## Translation contract and remaining scope

Use `res/values-<locale>/` variants with the same resource keys. Reader strings must
be plain text: positional `%1$s`, `%2$s` placeholders permit reordering; do not insert
markup or translate protocol IDs. Reader plural resources must include `other`.
The generator deliberately rejects unsupported XML markup and duplicate keys.
Android supplies missing-locale fallback. The reader also retains the generated
default catalog if native locale configuration is temporarily unavailable.

Terminology: Library contains Books and Notebooks; an Annotation can be a Highlight
or Handwritten Note; Writing Space is the ink region's size, not font spacing;
Queued Jobs are app work, distinct from calendar Tasks. Pen names are display labels,
not the stored enum spellings. `Ch.`, `Comp.` and `Rem.` are compact toolbar labels;
their accessibility descriptions provide the unabbreviated meaning. Brand names and
the `Aa` glyph are not prose for translation.

This is groundwork, not a claim of finished language packs or full legacy coverage.
Inherited dynamic search/OCR/recycle/task presentations and domain/third-party error
messages still need an incremental presentation-boundary pass; extracting their XML
does not translate every runtime state. No language picker or complete RTL writer
acceptance is claimed. Keep the Go 6 II layout/pen/ghosting pass next-to-last, after
functional changes, and release packaging last. Documentation/branding polish follows
settled code, per the user's Sep17 ordering.

## Verification for this checkpoint

- 535 app JVM tests across 82 suites, no failures/errors/skips.
- All 139 reader/browser regressions pass, including the five new locale checks.
- Qualification application and instrumentation APKs build successfully. They have
  not been installed as part of this checkpoint; native pseudo-locale selection is
  queued for the physical-device pass.
- Logs: `~/.cache/alexandria-localization-final-build.log` and
  `~/.cache/alexandria-locale-final-browser.log`.
- Final additional extraction guard run: all five locale checks pass in
  `~/.cache/alexandria-locale-guard-final.log`.
- Built qualification APK SHA-256:
  `1e85bbcc5eaadfff9f9d25747c7829c17b1ffac35df59541a8744760fd3f4e8c`;
  instrumentation APK:
  `0e76ec38f183a5a5450b5c161cdb6aa979d59819ea22dc46fa855e85f4f41056`.
