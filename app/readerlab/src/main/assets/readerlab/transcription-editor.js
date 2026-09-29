import { tr } from './reader-locale.js';

// One editor for every handwriting annotation. The native owner checks both ink
// and correction revisions; the browser never writes a replacement ink snapshot.
export function createTranscriptionEditor({ rpc, current, popups, anchor, report, changed = () => {} }) {
  const make = (tag, key, cls) => {
    const e = document.createElement(tag);
    if (key) e.textContent = tr(key);
    if (cls) e.className = cls;
    return e;
  };
  const dialog = make('dialog', null, 'anchoredPopup popupWide transcriptionEditor');
  dialog.id = 'transcriptionEditor';
  const heading = make('div', null, 'menuHeading');
  const title = make('strong', 'reader_edit_transcription'); title.id = 'transcriptionHeading';
  dialog.setAttribute('aria-labelledby', title.id);
  const cancel = make('button', 'reader_cancel_edit');
  heading.append(title, cancel);
  const status = make('p'); status.setAttribute('role', 'status');
  const input = make('textarea'); input.id = 'transcriptionText'; input.maxLength = 65536;
  input.setAttribute('aria-label', tr('reader_transcription')); input.dir = 'auto'; input.rows = 5;
  const body = make('div', null, 'menuFormBody');
  const actions = make('div', null, 'menuFormActions');
  const save = make('button', 'reader_save_transcription');
  const reset = make('button', 'reader_use_machine_transcription');
  actions.append(save, reset); body.append(status, input, actions); dialog.append(heading, body); document.body.append(dialog);
  let session, generation = 0;
  popups.register(dialog, { closeButton: cancel, onClose: () => { session = null; generation++; } });
  const valid = s => session === s && dialog.open && current()?.token === s.token;
  function busy(value) { save.disabled = reset.disabled = input.disabled = value; }
  async function commit(restore) {
    const s = session;
    if (!s || !valid(s) || s.running) return;
    // Keep the exact intent after a timeout: Retry must not mint a second write.
    s.intent ??= { token: s.token, annotation: s.annotation, command: crypto.randomUUID(),
      inputHash: s.value.inputHash, revision: s.value.revision, text: restore ? null : input.value };
    s.running = true; busy(true);
    try {
      await rpc('correctTranscription', s.intent);
      if (!valid(s)) return;
      popups.close(dialog); report(tr('reader_transcription_saved')); changed();
    } catch (error) {
      if (valid(s)) {
        status.textContent = error.message;
        // A conflict needs a fresh read; preserve the draft for copying/reopening.
        if (error.code === 'transcription_changed') {
          input.disabled = false; s.intent = null;
        } else {
          save.disabled = false; save.textContent = tr('reader_retry_transcription');
        }
      }
    } finally { s.running = false; }
  }
  save.onclick = () => void commit(false); reset.onclick = () => void commit(true);
  return {
    get active() { return dialog.open; },
    async open(annotation) {
      const token = current()?.token;
      if (!token) return;
      const epoch = ++generation;
      const value = await rpc('transcription', { token, annotation });
      if (epoch !== generation || current()?.token !== token) return;
      if (!value || typeof value.text !== 'string' || typeof value.inputHash !== 'string' || typeof value.revision !== 'string') throw new Error(tr('reader_transcription_unavailable'));
      input.value = value.text; status.textContent = tr(value.needsReview ? 'reader_transcription_review_ink_changed' : 'reader_transcription_correction_hint');
      save.textContent = tr('reader_save_transcription'); busy(false); reset.hidden = !value.corrected;
      popups.open(dialog, { anchor });
      session = { token, annotation, value }; input.focus({ preventScroll: true });
    },
  };
}
