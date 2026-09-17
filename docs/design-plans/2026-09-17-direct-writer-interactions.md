# Direct writer interactions

Return hook: [integration progress](2026-09-12-forestread-progress-review.md).

Requested behavior:

- A successful lasso returns the toolbar to the remembered pen. The completed
  selection and its action menu remain usable, including dragging the selection.
  Its temporary input mode prevents firmware ink from drawing through it. An
  outside pen contact dismisses the selection without also making a stroke.
  An empty lasso keeps the Lasso tool selected for another attempt.
- One finger can select, move and resize an existing text box regardless of the
  current toolbar tool. Empty-space finger contacts never create text or ink.
  Active/recent pen input is rejected as a likely palm contact; two-finger input
  cancels a box manipulation and remains available to the existing viewport pan.
  Canceled movement does not save a changed box; tap jitter has touch slop.
  A selected box keeps temporary text-input ownership until dismissed, so Pen can
  remain selected without firmware ink drawing behind the box action menu.
- New text and the Edit action use a native EditText positioned on the page. There
  is no full-screen text-entry modal. The separate Options action retains the
  existing style page. Existing text is omitted from the static bitmap while its
  editor is visible, so it cannot draw twice.
- Typing is visible immediately. Outside contact, keyboard Done, Back, tool/page
  navigation or pause finishes the edit through the existing save/undo/sync path.
  The outside contact is consumed through release, not reused for ink. Empty new
  drafts are discarded; existing empty edits retain the existing deletion behavior.
  Text is persisted on finishing, not separately authored for every keystroke.
- Firmware stays suspended while typing. The window temporarily makes room for
  the IME, and the editor follows the existing aspect-preserving page transform.
  The normal window mode is restored afterward. Font-loading/resize callbacks must
  not repaint firmware ink over the native editor or keyboard.

No schema, sync protocol, handwriting renderer or stored geometry format changes.
`TextBoxEditOverlay` owns both entry presentations and shares their existing commit
logic, rather than adding another persistence path.

## Qualification

- All 532 app JVM tests pass; qualification application and instrumentation APKs build.
- `WriterDirectInteractionQualificationTest` uses the real writer Activity, detected
  ink backend, native keyboard and disposable SQLite library. It dispatches typed
  MotionEvents to the canvas to check selection, movement, cancellation and dismissal;
  this is not a replacement for a human pen/palm/ghosting pass.
- Device installation is a certificate-matched in-place upgrade on the Viwoods Mini.
  Its interactive library is not used by the test.
- Final Mini run passed (`OK (1 test)`, 76.781 seconds), including the optional
  screenshot pause, empty-draft discard and saving on Back and Activity pause.
  A separate system screenshot confirmed inline text with the device's floating
  keyboard. Docked keyboards and physical pen/palm/ghosting remain human checks;
  the screenshot is not evidence about physical e-ink refresh quality.
- Qualification APK SHA-256:
  `4eb2354295186f2b80460bf62148864eee88022d84196d533201b3d31c416396`.

Build log: `~/.cache/alexandria-direct-writer-native-build.log`.
Device log: `~/.cache/alexandria-direct-writer-mini.log`.
