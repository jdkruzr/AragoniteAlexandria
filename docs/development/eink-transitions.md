# Destination-owned e-ink transitions

The user confirmed the committed-frame Settings ↔ Sync cleanup on the Go on
2026-09-14. Use this pattern for full-screen UI transitions, not just Settings.

## Ordering and ownership

1. Suspend the departing editor's firmware input/rendering using its existing lifecycle.
2. Make the destination opaque and ready. If its initial content is asynchronous, wait
   for the first usable result (including an error result), not every later status update.
3. Request `AfterDrawRefresh` from the visible destination. Hardware windows wait for
   Android frame commit and the following animation-frame boundary. Software windows
   use the after-draw fallback; they do not receive frame-commit callbacks.
4. At execution, recheck foreground/focus, attachment, visibility and destination identity.
   Call the backend's UI-only `refreshUiFrame`, never an editor bitmap push.

`OnDrawListener` plus `View.post` alone does not establish hardware submission.
WebView's `postVisualStateCallback` establishes content readiness for a subsequent draw,
not Android frame submission: follow it with the shared helper.

Cancel on pause, focus loss, destruction, destination replacement and return to ink.
A generation token also rejects late asynchronous/WebView readiness callbacks. Multiple
requests for one unchanged destination coalesce; a changed destination cancels the old
request before arming its own. Never scrub a departing Activity in `onPause`.

Submission and one extra frame boundary still do not prove physical panel completion.
Screenshots show framebuffer pixels, not ghosts on the glass. Device tests establish
ordering and invocation counts; physical acceptance remains a user/device check.

## Current consumers

| Destination | Readiness before the shared barrier |
| --- | --- |
| Shared Library entry and return | Visible library surface; independent thumbnail updates stay partial |
| Settings and internal sections | Section built; Sync waits for its first private-state load |
| Writer full-screen UI | Overlay visible; Pages waits for initial rows and scroll target |
| Reader pages, completed/cancelled annotations, image-view refreshes and foreground return | WebView visual-state callback, with generation and active-ink guards |
| Reader renderer-recovery panel | Opaque native recovery panel, not the dead WebView |

This is not an instruction to full-flash every control, scroll, thumbnail, recognition
result, popup or status update. Shelf content continues loading incrementally. The
debug-only Library Setup / Shared Ink Session Check harness is not product chrome.

## Ink is a separate path

Keep Writer `refreshEditorTransition`, pen previews, annotation input readiness and
native bitmap/firmware reconciliation on their existing ink-specific paths. UI cleanup
must not call `DrawView.gcRefresh` or attach a pen surface: those can composite a notebook
over a menu on one backend and stall live input on another. Finishing an annotation hands
ownership back to WebView first; only then may the reading frame request UI cleanup.

## Regression checks

`SharedSettingsQualificationTest` checks commit ordering, cancellation after submission,
coalescing, readiness and section navigation. `WriterTransitionQualificationTest` checks
one Pages refresh, no extra refresh on ordinary invalidation, and no late Pages cleanup
after an immediate return to writing. Reader annotation tests check exactly one settled
refresh on Finish/Cancel and no full refresh for recognition-only updates. Keep renderer
recovery and Writer-to-Library return tests in the device regression pass as well.
