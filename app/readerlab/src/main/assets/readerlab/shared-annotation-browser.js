import { tr, plural, number } from './reader-locale.js';
// A transient view of the native owner's read-only search pages. No browser database.
export function setupSharedAnnotationBrowser($, { rpc, current, blocked, navigate, correct, report }) {
  const active = () => $('chapters').open && !$('annotationBrowser').hidden;
  let generation = 0, timer, state, recognitionRevision = -1;
  function recognition(value) {
    if (!value || typeof value.message !== 'string' || !Number.isSafeInteger(value.revision) || value.revision < recognitionRevision) return;
    $('recognitionPanel').hidden = false; $('recognitionStatus').textContent = value.message;
    $('retryRecognition').hidden = !value.retryable;
    if ((recognitionRevision >= 0 || value.revision > 0) && recognitionRevision !== value.revision && active()) {
      generation++; clearTimeout(timer); timer = setTimeout(search, 250);
    }
    recognitionRevision = value.revision;
  }
  window.forestReadRecognitionChanged = recognition;
  const text = (tag, value, cls) => {
    const e = document.createElement(tag); e.textContent = value;
    if (cls) e.className = cls;
    return e;
  };
  const valid = s => state === s && s.generation === generation && active() && current()?.token === s.token;
  function count(s, searching = false) {
    let message = tr('reader_search_counts',plural('reader_search_results',s.matches),plural('reader_search_checked',s.scanned));
    if(searching) message=tr('reader_searching_counts',message);
    if(s.unavailable) message=tr('reader_status_detail',message,plural('reader_search_unavailable',s.unavailable));
    $('annotationCount').textContent = message;
  }
  function append(row) {
    const a = row.annotation, note = a.height > 0;
    const article = text('article', '', 'annotationEntry'); article.dataset.annotationId = a.id;
    const jump = text('button', '', 'annotationJump');
    jump.append(text('strong', row.recognized || (note ? row.recognitionAvailable ? tr('reader_no_recognized_words') : tr('reader_no_recognized_text_yet') : tr('reader_highlight')), 'annotationText'));
    if (a.anchor?.quote) jump.append(text('span', a.anchor.quote, 'annotationQuote'));
    const kind=tr(a.anchor?.presentation==='sticky'?'reader_sticky_note':note?'reader_handwritten_note':'reader_highlight');
    jump.append(text('small', tr(a.anchor?.target?.type==='page'?'reader_pdf_annotation_location':'reader_annotation_location',number((a.anchor?.section ?? 0) + 1),kind)));
    if (row.recognitionTruncated) jump.append(text('small', tr('reader_text_preview_shortened_full_text_searched')));
    jump.title = tr('reader_go_to_annotation');
    jump.onclick = async () => {
      if (blocked()) return;
      jump.disabled = true;
      try { await navigate(a.id); }
      catch (error) { report(error.message); }
      finally { jump.disabled = false; }
    };
    article.append(jump);
    if (row.needsReview) article.append(text('small', tr('reader_transcription_review_ink_changed')));
    if (note && correct) {
      const edit = text('button', tr('reader_edit_transcription'), 'editTranscription');
      edit.onclick = async () => {
        if (blocked()) return;
        edit.disabled = true;
        try { await correct(a.id); } catch (error) { report(error.message); }
        finally { edit.disabled = false; }
      };
      article.append(edit);
    }
    $('annotationRows').append(article);
  }
  async function scan(s) {
    if (!valid(s) || s.running) return;
    s.running = true; $('moreAnnotations').hidden = true; count(s, true);
    let added = 0;
    try {
      do {
        const page = await rpc('browseAnnotations', { token: s.token, after: s.after ?? '', ...s.filters });
        if (!valid(s)) return;
        if (!Array.isArray(page?.entries) || page.entries.length > 16 || !Number.isInteger(page.scanned) ||
            page.scanned < 0 || page.scanned > 16 || !Number.isInteger(page.unavailable) || page.unavailable < 0 ||
            page.unavailable + page.entries.length > page.scanned ||
            (page.next != null && (typeof page.next !== 'string' || page.next <= (s.after ?? '') || !page.scanned))) {
          throw new Error(tr('reader_annotation_search_returned_an_invalid_page'));
        }
        if (s.scanned + page.scanned > 4096 || s.bytes + JSON.stringify(page).length > 2 * 1024 * 1024) {
          throw new Error(tr('reader_search_limit_reached_narrow_the_search'));
        }
        const ids = new Set();
        for (const row of page.entries) {
          if (typeof row.annotation?.id !== 'string' || typeof row.recognized !== 'string' ||
              s.seen.has(row.annotation.id) || ids.has(row.annotation.id)) throw new Error(tr('reader_annotation_search_returned_a_duplicate_or_invalid_result'));
          ids.add(row.annotation.id);
        }
        s.bytes += JSON.stringify(page).length;
        for (const row of page.entries) {
          s.seen.add(row.annotation.id); append(row); s.matches++; added++;
        }
        s.scanned += page.scanned; s.unavailable += page.unavailable; s.after = page.next;
        count(s, s.after != null);
        // Yield between small native pages; superseding a query/closing never queues a book scan.
        await new Promise(resolve => setTimeout(resolve, 0));
      } while (valid(s) && s.after != null && added < 64);
      if (!valid(s)) return;
      count(s);
      if (!s.matches) $('annotationRows').append(text('p', s.unavailable ? tr('reader_some_annotations_are_unavailable_search_is_incomplete') : s.filters.query ? tr('reader_no_matches') : tr('reader_no_annotations_yet'), 'listEmpty'));
      $('moreAnnotations').textContent = tr('reader_show_more'); $('moreAnnotations').hidden = s.after == null;
    } catch (error) {
      if (valid(s)) {
        count(s); $('annotationCount').textContent = tr('reader_status_detail',$('annotationCount').textContent,error.message);
        $('moreAnnotations').textContent = tr('reader_retry_search'); $('moreAnnotations').hidden = false;
      }
    } finally { s.running = false; }
  }
  function search() {
    clearTimeout(timer);
    if (!active() || !current()) return;
    state = { generation: ++generation, token: current().token, after: '', scanned: 0, matches: 0, unavailable: 0, bytes: 0, seen: new Set(),
      filters: { query: $('annotationSearch').value.trim(), kind: $('annotationKind').value, scope: $('annotationSearchScope').value } };
    $('annotationRows').replaceChildren(); void scan(state);
  }
  function show(reset = false) {
    if (!current() || blocked()) return;
    $('annotationBook').textContent = current().title;
    if(reset || state?.token !== current().token) { $('annotationSearch').value = ''; $('annotationKind').value = 'all'; $('annotationSearchScope').value = 'all'; }
    search();
    const token = current().token;
    void rpc('recognitionState', { token }).then(value => { if(current()?.token === token) recognition(value); }).catch(() => {});
  }
  $('retryRecognition').onclick = async () => {
    $('retryRecognition').disabled = true;
    try { await rpc('recognitionRetry', { token: current().token }); }
    catch(error) { report(error.message); }
    finally { $('retryRecognition').disabled = false; }
  };
  $('annotationSearch').oninput = () => { generation++; clearTimeout(timer); timer = setTimeout(search, 180); };
  for (const id of ['annotationKind', 'annotationSearchScope']) $(id).onchange = search;
  $('moreAnnotations').onclick = () => { if (state && valid(state)) { $('annotationRows').querySelectorAll('.listEmpty').forEach(e => e.remove()); void scan(state); } };
  return { show, hide: () => { generation++; clearTimeout(timer); } };
}
