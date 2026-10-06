import { tr, plural, number } from './reader-locale.js';
// A transient view of the native owner's read-only search pages. No browser database.
export function setupSharedAnnotationBrowser($, { rpc, current, blocked, navigate, correct, report }) {
  const active = () => $('chapters').open && !$('annotationBrowser').hidden;
  let generation = 0, timer, state, recognitionRevision = -1, tags = new Map(), tagsToken = null;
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
    const chips = text('span', '', 'annotationTags');
    jump.append(chips);
    article.append(jump);
    const side = text('div', '', 'annotationSide');
    const star = text('button', '', 'annotationStar');
    const paint = () => {
      star.textContent = row.starred ? '★' : '☆'; star.setAttribute('aria-pressed', String(!!row.starred));
      star.setAttribute('aria-label', tr(row.starred ? 'reader_unstar' : 'reader_star')); star.title = star.getAttribute('aria-label');
      const names = (row.tags ?? []).map(id => tags.get(id)).filter(Boolean).sort((x, y) => x.localeCompare(y));
      chips.textContent = names.length ? tr('reader_tag_list', names.join(', ')) : ''; chips.hidden = !names.length;
    };
    paint(); article.repaint = paint;
    const act = (button, work) => async () => {
      if (blocked()) return;
      button.disabled = true;
      try { await work(); } catch (error) { report(error.message); }
      finally { button.disabled = false; }
    };
    star.onclick = act(star, async () => {
      const next = !row.starred;
      await rpc('setAnnotationStar', { token: current().token, annotation: a.id, starred: next, command: crypto.randomUUID() });
      row.starred = next; paint();
    });
    const editTags = text('button', tr('reader_tags'), 'annotationTagButton');
    editTags.setAttribute('aria-expanded', 'false');
    editTags.onclick = act(editTags, async () => {
      const open = article.querySelector('.tagEditor');
      if (open) { open.remove(); editTags.setAttribute('aria-expanded', 'false'); return; }
      await loadTags();
      article.append(tagEditor(row, a.id, paint)); editTags.setAttribute('aria-expanded', 'true');
    });
    side.append(star, editTags);
    if (note && correct) {
      const edit = text('button', tr('reader_edit_transcription'), 'editTranscription');
      edit.onclick = act(edit, () => correct(a.id));
      side.append(edit);
    }
    article.append(side);
    if (row.needsReview) article.append(text('small', tr('reader_transcription_review_ink_changed'), 'annotationReview'));
    $('annotationRows').append(article);
  }
  /** Inline checklist of every tag plus New Tag. Each change saves the entry's whole tag set. */
  function tagEditor(row, annotation, paint) {
    const box = text('div', '', 'tagEditor');
    const save = async next => {
      await rpc('setAnnotationTags', { token: current().token, annotation, tags: next, command: crypto.randomUUID() });
      row.tags = next; paint();
    };
    const list = text('div', '', 'tagChoices');
    const fill = () => {
      list.replaceChildren();
      if (!tags.size) list.append(text('p', tr('reader_no_tags_yet'), 'listEmpty'));
      for (const [id, name] of [...tags].sort((x, y) => x[1].localeCompare(y[1]))) {
        const label = text('label', '', 'tagChoice'), box = document.createElement('input');
        box.type = 'checkbox'; box.checked = (row.tags ?? []).includes(id);
        box.onchange = async () => {
          box.disabled = true;
          const next = box.checked ? [...new Set([...(row.tags ?? []), id])] : (row.tags ?? []).filter(t => t !== id);
          try { await save(next); } catch (error) { box.checked = !box.checked; report(error.message); }
          finally { box.disabled = false; }
        };
        label.append(box, text('span', name)); list.append(label);
      }
    };
    fill();
    const form = text('form', '', 'tagCreate');
    const input = document.createElement('input');
    input.type = 'text'; input.maxLength = 64; input.placeholder = tr('reader_new_tag'); input.setAttribute('aria-label', tr('reader_new_tag'));
    const add = text('button', tr('reader_add_tag')); add.type = 'submit';
    form.append(input, add);
    form.onsubmit = async event => {
      event.preventDefault();
      const name = input.value.trim().replace(/\s+/g, ' ');
      if (!name || blocked()) return;
      add.disabled = true;
      try {
        const id = await rpc('createTag', { token: current().token, name, command: crypto.randomUUID() });
        if (typeof id !== 'string') throw new Error(tr('reader_annotation_search_returned_an_invalid_page'));
        if (!tags.has(id)) { tags.set(id, name); fillFilter(); }
        await save([...new Set([...(row.tags ?? []), id])]);
        input.value = ''; fill();
      } catch (error) { report(error.message); }
      finally { add.disabled = false; }
    };
    box.append(list, form);
    return box;
  }
  async function loadTags() {
    const token = current()?.token;
    const list = await rpc('listTags', { token });
    if (!Array.isArray(list) || list.length > 512 || list.some(t => typeof t?.id !== 'string' || typeof t?.name !== 'string')) return;
    if (current()?.token !== token) return;
    tags = new Map(list.map(t => [t.id, t.name])); tagsToken = token; fillFilter();
  }
  function fillFilter() {
    const select = $('annotationTag'), value = select.value;
    const option = (v, label) => { const o = document.createElement('option'); o.value = v; o.textContent = label; return o; };
    select.replaceChildren(option('', tr('reader_all_tags')), ...[...tags].sort((x, y) => x[1].localeCompare(y[1])).map(([id, name]) => option(id, name)));
    select.value = tags.has(value) ? value : '';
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
      filters: { query: $('annotationSearch').value.trim(), kind: $('annotationKind').value, scope: $('annotationSearchScope').value,
        tag: $('annotationTag').value, starred: $('annotationStarred').getAttribute('aria-pressed') === 'true' } };
    $('annotationRows').replaceChildren(); void scan(state);
  }
  function show(reset = false) {
    if (!current() || blocked()) return;
    $('annotationBook').textContent = current().title;
    if(reset || state?.token !== current().token) {
      $('annotationSearch').value = ''; $('annotationKind').value = 'all'; $('annotationSearchScope').value = 'all';
      $('annotationTag').value = ''; $('annotationStarred').setAttribute('aria-pressed', 'false');
    }
    if (tagsToken !== current().token) { tags = new Map(); fillFilter(); }
    search();
    // Tag names arrive after the first page; repaint chips and the filter once they do.
    void loadTags().then(() => $('annotationRows').querySelectorAll('.annotationEntry').forEach(e => e.repaint?.())).catch(() => {});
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
  for (const id of ['annotationKind', 'annotationSearchScope', 'annotationTag']) $(id).onchange = search;
  $('exportDigest').onclick = async () => {
    if (blocked() || !current()) return;
    $('exportDigest').disabled = true;
    try { await rpc('exportDigest', { token: current().token }); } catch (error) { report(error.message); }
    finally { $('exportDigest').disabled = false; }
  };
  $('annotationStarred').onclick = () => {
    const button = $('annotationStarred');
    button.setAttribute('aria-pressed', String(button.getAttribute('aria-pressed') !== 'true')); search();
  };
  $('moreAnnotations').onclick = () => { if (state && valid(state)) { $('annotationRows').querySelectorAll('.listEmpty').forEach(e => e.remove()); void scan(state); } };
  return { show, hide: () => { generation++; clearTimeout(timer); } };
}
