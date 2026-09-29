# Fountain Taper

The Writer and shared Reader Penus expose independent Start Taper and End Taper
choices: Off, Short, Medium, Long. Both default to Off. Choices are local Settings
fields shared by Reader and Writer, apply only to new Fountain strokes, and remain
remembered when another pen is selected.

## Rendering and storage

- Keep native low-latency preview unchanged, including on Boox. Taper settles at
  pen-up. Do not silently switch Fountain to the matched/software-preview path.
- `StrokeBuilder.toStroke()` is the original live snapshot; `finish()` invokes
  the shared pure `FountainTaper.finish` exactly once for the completed stroke.
- Taper lengths are 3, 6, or 12 maximum nib widths in virtual page space, capped
  at 45% of stroke arc length per end. Smoothstep ramps preserve a central body.
  No screen dimensions, refresh mode, sample count or stroke duration enter the
  shape. Stationary dots are unchanged.
- Finalization bakes the width profile into the existing logarithmic-pressure
  representation, using a zero minimum width so a tip can be finer than the
  ordinary Fountain minimum. **For tapered strokes, saved pressure is the shaped
  rendering profile, not unmodified digitizer pressure.** Raw builder samples
  remain untouched during capture. Off and non-Fountain strokes are unchanged.
- At most 146 interpolation samples are added around the ends; work is linear
  in the original point count. Coordinates, time and pen dynamics are interpolated.
- No new stroke columns, wire hash, brush version, server deployment or database
  migration. Existing serializers and the canonical renderer preserve the baked
  profile across reload, sync, clipboard, undo, erasing and exports. Never apply
  taper again on load, redraw or to eraser fragments. Existing strokes cannot be
  retroactively re-tapered from the current Penu settings.

## Checks

- `FountainTaperTest`: defaults, independent ends, level ordering, sparse/dense
  input, dots, bounded interpolation and unchanged native-preview snapshots.
- `FountainTaperStorageTest`: save/reopen, eraser fragments and existing sync
  transport into another library with default-Off settings.
- `FountainTaperReaderCodecTest`: existing Reader validation, lossless codec
  round trip and stable fingerprint.
- `FountainTaperQualificationTest`: detached Android Writer/Reader views, unchanged
  native preview routing, commit/replay pixel equality, visible tapered tips and
  small-screen Penu controls. No user-library mutation or Activity navigation.
- Shared-reader browser test: independent controls, preserved choices across pen
  changes, RPC payload and no document reflow when the menu changes.

Interactive qualification builds must include `-PreaderQualificationNetwork=true`;
the network-restricted build remains for deliberate offline qualification. The
shared ML Kit adapters now reject missing manifest permissions before SDK access
because its downloader can otherwise crash asynchronously on its own executor.
These are permission checks, not connectivity checks: downloaded models still
work offline in a normally permissioned build.
