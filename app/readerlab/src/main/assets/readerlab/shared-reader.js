import { tr, plural, number, percent, configureLocale } from './reader-locale.js';
import { Reader } from './reader.js';
import { createPopupHost } from './popups.js';
import { setupImageZoom } from './image-zoom.js';
import { loadAnnotations, createInkSlices } from './shared-annotations.js';
import { setupSharedSelection } from './shared-selection.js';
import { moreIcon } from './icons.js';
import { setupEditorTools } from './shared-tools.js';
import { setupSharedAnnotationBrowser } from './shared-annotation-browser.js';
import { setupScreenPagination } from './screen-pagination.js';
import { createTranscriptionEditor } from './transcription-editor.js';
import { setupSharedStickies } from './shared-stickies.js';
import { isSticky } from './sticky-anchors.js';
import { setupPdfControls } from './pdf-controls.js';
const $ = id => document.getElementById(id);
const reader = new Reader($('reader'));
reader.savedHighlightActions = true;
for (const button of document.querySelectorAll('[data-icon="more"]')) button.append(moreIcon());
const defaults = { ...reader.prefs };
const pending = new Map(); let sequence = 0, current, opening = false;
let positionWrites=Promise.resolve(),lastPosition='';
let editing = null, toolsUI, annotationNavigation = false, nativeLibrary = false, nativeLibraryOpen = false;
const report = message => { $('status').textContent = message; };
const run = fn => async () => { try { await fn(); } catch (error) { report(error.message); } };
let remainingProgress=false;
const pagination=setupScreenPagination(reader,{blocked:()=>opening || !!editing || nativeLibraryOpen,
  changed:({state,progress})=>{
    $('bookProgress').disabled=!progress;
    $('progressPages').textContent=progress?tr('reader_pages_fraction',number(remainingProgress?progress.remaining:progress.page),number(progress.total)):state==='calculating'?tr('reader_calculating'):'— / —';
    $('progressPercent').textContent=progress?tr(remainingProgress?'reader_progress_remaining':'reader_progress_completed',percent(remainingProgress?100-progress.percent:progress.percent)):tr(remainingProgress?'reader_rem':'reader_comp');
    $('bookProgress').setAttribute('aria-label',progress?tr(remainingProgress?'reader_pages_remaining_description':'reader_pages_completed_description',number(remainingProgress?progress.remaining:progress.page),number(progress.total)):tr('reader_calculating_screen_pages'));
  }});
$('bookProgress').onclick=()=>{remainingProgress=!remainingProgress;pagination.update();};
window.forestReadPagination=()=>pagination.state();
reader.addEventListener('navigated',()=>{
  if(opening || editing || !current || !reader.location)return;
  const value={version:1,section:reader.index,offset:Math.max(0,reader.location.offset??0)};
  const key=JSON.stringify([current.book,value]);if(key===lastPosition)return;
  const token=current.token,command=crypto.randomUUID();lastPosition=key;
  positionWrites=positionWrites.then(()=>rpc('position',{token,command,value})).catch(()=>{
    if(lastPosition===key)lastPosition='';report(tr('reader_could_not_save_reading_position'));
  });
});
// During terminal readback the native surface remains visible. Intermediate page/tile
// notifications must not request display-wide flashes; Finish publishes one settled frame.
const refreshReading = () => editing || selectionUI.pending || annotationNavigation || nativeLibraryOpen ? Promise.resolve() : rpc('refresh');
const inkSlices = createInkSlices(reader, rpc, () => current, report, refreshReading);
let resizePending = false, resizeTimer, viewportSize = `${$('reader').clientWidth}:${$('reader').clientHeight}`;
function reflowAfterResize() {
  if (!resizePending || editing || opening || reader.opening || reader.busy || reader.navigationLocked || reader.turning || !reader.doc || selectionUI.pending || annotationNavigation) return;
  resizePending = false; reader.reflow().catch(error => report(error.message));
}
new ResizeObserver(() => {
  const size = `${$('reader').clientWidth}:${$('reader').clientHeight}`;
  if (size === viewportSize) return;
  viewportSize = size; resizePending = true;
  clearTimeout(resizeTimer); resizeTimer = setTimeout(reflowAfterResize, 150);
}).observe($('reader'));
reader.addEventListener('rects', ({ detail }) => { inkSlices.update(detail); reflowAfterResize(); });
reader.addEventListener('navigationlock', reflowAfterResize);
function rpc(action, args = {}) {
  if (!window.ForestRead) return Promise.reject(new Error(tr('reader_shared_library_bridge_unavailable')));
  if (pending.size >= 16) return Promise.reject(new Error(tr('reader_reader_is_busy')));
  const id = String(++sequence);
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => { pending.delete(id); reject(new Error(tr('reader_reader_action_timed_out'))); }, 120000);
    pending.set(id, { resolve, reject, timer });
    ForestRead.postMessage(JSON.stringify({ id, action, ...args }));
  });
}
if (window.ForestRead) ForestRead.onmessage = ({ data }) => {
  const message = JSON.parse(data), request = pending.get(message.id);
  if (!request) { if (message.result?.token) rpc('release', { token: message.result.token }).catch(() => {}); return; }
  clearTimeout(request.timer); pending.delete(message.id);
  message.error ? request.reject(Object.assign(new Error(message.error), { code: message.code })) : request.resolve(message.result);
};
await configureLocale(rpc);
const popups = createPopupHost({ onChange: () => { reader.highlightMenuOpen = nativeLibraryOpen || !!document.querySelector('dialog[open]'); reflowAfterResize(); void toolsUI?.popupChanged(); } });
const pdfControls=setupPdfControls(reader,{popups,anchor:$('reading'),report,refresh:()=>rpc('refresh'),promptVisibility:active=>rpc('readerPrompt',{active})});
window.forestReadCancelPrompt=()=>pdfControls.cancelPassword();
for (const [dialog, closeButton] of [['shelves', 'closeShelves'], ['settings', 'closeSettings']]) popups.register($(dialog), { closeButton: $(closeButton) });
setupImageZoom(reader, { native: () => rpc('refresh').catch(() => {}), syncMenuInput: () => {} });
const text = (tag, value) => { const element = document.createElement(tag); element.textContent = value; return element; };
async function shelves(after = null) {
  $('browseAnnotations').hidden = !current;
  const page = await rpc('list', { after });
  if (!after) $('bookRows').replaceChildren();
  if (!page.books.length && !after) $('bookRows').append(text('p', tr('reader_no_books_yet_import_an_epub_or_mobi_to_begin')));
  for (const book of page.books) {
    const row = text('button', book.ready ? book.title : tr('reader_content_pending',book.title));
    row.className = 'contentsEntry'; row.disabled = !book.ready; row.dataset.book = book.id;
    row.onclick = run(() => open(book.id)); $('bookRows').append(row);
  }
  if (page.next) { const more = text('button', tr('reader_show_more')); more.onclick = run(async () => { more.remove(); await shelves(page.next); }); $('bookRows').append(more); }
  return page.editing || page.resumeBook;
}
async function open(book) {
  if (opening || editing || reader.selection || selectionUI.pending) return;
  opening = true; let prepared;
  try {
    await positionWrites;
    prepared = await rpc('open', { book });
    const saved = await loadAnnotations(rpc, prepared.token);
    if (prepared.editing && !prepared.editing.terminal) {
      const frozen = { ...prepared.editing.metadata, strokes: [] };
      saved.annotations = saved.annotations.filter(a => a.id !== frozen.id); saved.annotations.push(frozen);
    }
    let file;
    if(prepared.mediaType==='application/pdf')file={url:prepared.url,name:prepared.title,type:prepared.mediaType};
    else {
      const response = await fetch(prepared.url); if (!response.ok) throw new Error(tr('reader_book_content_unavailable'));
      file = new File([await response.blob()], prepared.title, { type: prepared.mediaType });
    }
    popups.close($('shelves')); reader.highlightMenuOpen = false;
    await reader.open(file, { annotations: saved.annotations, prefs: { ...defaults, ...prepared.preferences }, location:prepared.location }, { hash: book });
    lastPosition=JSON.stringify([book,{version:1,section:reader.index,offset:Math.max(0,reader.location?.offset??0)}]);
    if(prepared.location && prepared.locationFromOtherDevice) rpc('caughtUp').catch(()=>{});
    const old = current; current = prepared; prepared = null;
    $('title').textContent = current.title;
    $('reading').textContent=reader.pdf?'PDF':'Aa';
    $('reading').setAttribute('aria-label',tr(reader.pdf?'reader_pdf_controls':'reader_reading_settings'));
    if (old) await rpc('release', { token: old.token });
    report(saved.unavailable ? plural('reader_unavailable_annotations',saved.unavailable) : tr('reader_shared_library_saved_annotations_loaded'));
    reader.reportRects();
    await rpc('rendered', { book });
    void publishOutline(current.token, reader.book);
    if (current.editing) {
      if (current.editing.terminal) await rpc('editDetach', { token: current.token });
      else {
        const annotation = reader.annotations.find(a => a.id === current.editing.metadata.id);
        await reader.goTo({ section: annotation.anchor.section, annotation: annotation.id, canvasY: current.editing.canvasY });
        if(isSticky(annotation.anchor))reader.stickyOverlay.open(annotation,current.editing.canvasY);
        await beginEdit({ annotation });
      }
    }
  } finally { opening = false; if (prepared) await rpc('release', { token: prepared.token }); reflowAfterResize(); }
}
$('library').onclick = run(async () => {
  if(editing || opening || selectionUI.pending || reader.selection || annotationNavigation) return;
  reader.stickyOverlay.close();
  if(nativeLibrary) {
    nativeLibraryOpen=true;reader.highlightMenuOpen=true;
    try {await rpc('library');} catch(error) {nativeLibraryOpen=false;reader.highlightMenuOpen=false;throw error;}
  } else {await shelves();popups.open($('shelves'), {anchor:$('library')});}
});
$('appSettings').onclick = run(async () => {
  if(editing || opening || selectionUI.pending || reader.selection || annotationNavigation) return;
  reader.stickyOverlay.close();
  for(const dialog of document.querySelectorAll('dialog[open]')) popups.close(dialog);
  await rpc('settings');
});
window.forestReadLibraryClosed = () => {
  nativeLibraryOpen=false;reader.highlightMenuOpen=!!document.querySelector('dialog[open]');void refreshReading();
};
window.forestReadLibraryTitle = (book,title) => {if(current?.book===book && typeof title==='string') {current.title=title;$('title').textContent=title;}};
/** [annotation]: jump straight to that annotation once the book is open (library search, links).
 * The book counts as opened even if the jump fails; the failure is reported in the reader. */
// The book is still loaded from an earlier visit, and another device may have read further since.
// Move to the newest position; when that is this device's own, it is already the current page.
// Like opening, this never saves the pulled position as a new one.
async function resumeLatest(book) {
  await positionWrites;
  // Annotations other devices made meanwhile are in the library but not in this loaded view.
  const saved=await loadAnnotations(rpc,current.token).catch(()=>null);
  const changed=!!saved && current?.book===book && JSON.stringify(saved.annotations)!==JSON.stringify(reader.annotations);
  if(changed) reader.annotations=saved.annotations;
  const resume=await rpc('resumePosition',{book}).catch(()=>null);const location=resume?.location;
  const valid=location && current?.book===book && Number.isInteger(location.section) && Number.isInteger(location.offset);
  if(!valid || (location.section===reader.index && location.offset===Math.max(0,reader.location?.offset??0))) {
    if(changed) await reader.reflow({...reader.location});
    return;
  }
  await reader.goTo(location);
  lastPosition=JSON.stringify([book,{version:1,section:reader.index,offset:Math.max(0,reader.location?.offset??0)}]);
  if(resume.locationFromOtherDevice) rpc('caughtUp').catch(()=>{});
}
// Open first, then sync: the book appears at once from what this device knows, and a newer
// position or annotations from another device follow a moment later. Moves only if the reader
// hasn't turned a page meanwhile.
async function catchUpAfterOpen(book) {
  const here=lastPosition;
  const synced=await rpc('catchUp').catch(()=>false);
  if(synced!==true || current?.book!==book || editing || opening || annotationNavigation || selectionUI.pending || reader.selection || lastPosition!==here) return;
  await resumeLatest(book).catch(error=>report(error.message));
}
window.forestReadLibraryOpen = async (book,annotations=false,annotation=null) => {
  try {
    if(editing || opening || selectionUI.pending || reader.selection || annotationNavigation) throw new Error(tr('reader_finish_the_current_action_first'));
    nativeLibraryOpen=false;reader.highlightMenuOpen=false;
    if(current?.book!==book) await open(book); else await resumeLatest(book);
    if(current?.book!==book) throw new Error(tr('reader_book_could_not_be_opened'));
    await inkSlices.settled();
    if(typeof annotation==='string' && annotation) {
      await rpc('libraryOpened',{ok:true});
      await navigateToAnnotation(annotation).catch(error=>report(error.message));
      return;
    }
    if(annotations) $('browseAnnotations').click();
    await rpc('libraryOpened',{ok:true});
    if(!annotations) void catchUpAfterOpen(book);
  } catch(error) {
    nativeLibraryOpen=true;reader.highlightMenuOpen=true;report(error.message);await rpc('libraryOpened',{ok:false});
  }
};
$('import').onclick = run(async () => { if(!editing) await rpc('import'); });
window.forestReadImported = run(async () => { await shelves(); report(tr('reader_book_imported_into_shared_library')); });
$('prev').onclick = run(() => reader.turn(-1)); $('next').onclick = run(() => reader.turn(1));
reader.addEventListener('page', ({ detail }) => { $('page').textContent = tr(reader.pdf?'reader_pdf_page_short':'reader_chapter_short',number(detail.index + 1)); refreshReading().catch(() => {}); });
reader.addEventListener('error', ({ detail }) => report(detail.message));
const selectionUI = setupSharedSelection(reader, $, { rpc, current: () => current, editing: () => editing, beginEdit, correct:id=>transcriptionEditor.open(id), report, popups, settled: () => inkSlices.settled() });
toolsUI = setupEditorTools(reader, $, { rpc, current: () => current, getEdit: () => editing, attachEdit, report, popups });
const transcriptionEditor = createTranscriptionEditor({ rpc, current: () => current, popups, anchor: $('contents'), report });
const stickyUI=setupSharedStickies(reader,{rpc,current:()=>current,editing:()=>editing,beginEdit,correct:id=>transcriptionEditor.open(id),report,popups,anchorButton:$('contents')});
const annotationBrowser = setupSharedAnnotationBrowser($, { rpc, current: () => current, report,
  correct: id => transcriptionEditor.open(id),
  blocked: () => !!editing || opening || !!reader.selection || selectionUI.pending || annotationNavigation,
  navigate: navigateToAnnotation,
});
/** Report where chapters start (section index → TOC title) so library views can name them.
 * Best effort and bounded; PDFs are labelled by page natively. */
async function publishOutline(token, book) {
  try {
    if (reader.pdf || !book?.toc?.length) return;
    const starts = new Map(), queue = [];
    (function visit(items) { for (const item of items ?? []) { if (queue.length >= 1000) return; queue.push(item); visit(item.subitems); } })(book.toc);
    for (const item of queue) {
      if (item.href == null || book.isExternal?.(item.href)) continue;
      // resolveHref may return synchronously; only a rejected or thrown lookup is skipped.
      const target = await Promise.resolve().then(() => book.resolveHref(item.href)).catch(() => null);
      const label = String(item.label ?? '').replace(/\s+/g, ' ').trim().slice(0, 200);
      if (Number.isInteger(target?.index) && label && !starts.has(target.index)) starts.set(target.index, label);
    }
    if (current?.token === token && starts.size) await rpc('bookOutline', { token, sections: [...starts].slice(0, 2048) });
  } catch { /* Labels fall back to section numbers. */ }
}
/** Jump to one stored annotation. Host-owned navigation holds the input lock across fresh
 * readback, chapter load and tiles. Shared by the Annotations tab and library deep links. */
async function navigateToAnnotation(id) {
  annotationNavigation = true;
  popups.close($('chapters')); reader.highlightMenuOpen = true;
  for (const key of ['library', 'contents', 'reading', 'prev', 'next', 'appSettings']) $(key).disabled = true;
  try {
    const saved = await loadAnnotations(rpc, current.token);
    const a = saved.annotations.find(a => a.id === id);
    if (!a || !Number.isInteger(a.anchor?.section) || !reader.book.sections[a.anchor.section]) throw new Error(tr('reader_annotation_unavailable_stored_data_preserved'));
    reader.annotations = saved.annotations;
    reader.stickyOverlay.close();
    await reader.pageTurn;
    await reader.renderer.goTo({ index: a.anchor.section, anchor: 0 });
    await reader.reflow(a.height > 0 ? { section: a.anchor.section, annotation: a.id, canvasY: 0, offset: a.anchor.start }
      : { section: a.anchor.section, offset: a.anchor.start });
    if(isSticky(a.anchor))reader.stickyOverlay.open(a);
    await inkSlices.settled();
    report(reader.anchorState(a).status === 'unresolved' ? tr('reader_passage_could_not_be_located_stored_annotation_preserved') : tr('reader_annotation_tap_the_highlight_or_writing_to_edit'));
  } finally {
    reader.highlightMenuOpen = false; annotationNavigation = false;
    for (const key of ['library', 'contents', 'reading', 'prev', 'next', 'appSettings']) $(key).disabled = false;
    await rpc('refresh').catch(() => report(tr('reader_refresh_unavailable')));
  }
}
reader.addEventListener('edit', ({detail}) => { void beginEdit(detail).catch(error => report(error.message)); });
function editChrome(active) {
  document.body.toggleAttribute('data-native-edit', active); $('editControls').hidden = !active;
  for(const id of ['library','contents','reading','prev','next','import','apply','appSettings']) $(id).disabled = active;
}
function visibleSlot(annotation) {
  const viewport = $('reader').getBoundingClientRect();
  return reader.annotationElements().filter(e=>e.dataset.annotation===annotation.id)
    .map(e=>reader.slotRect(e)).find(r=>r.x>=viewport.x-2 && r.x<viewport.right-2 && r.y<viewport.bottom && r.y+r.height>viewport.top);
}
async function beginEdit({annotation,slot}) {
  if(editing || !current) return;
  slot ??= visibleSlot(annotation);
  if(!slot) throw new Error(tr('reader_tap_a_visible_writing_region_to_edit'));
  editing = { annotation, slot, command: crypto.randomUUID(), attached:false, ending:null };
  reader.setEditing(annotation.id); editChrome(true); $('retryInk').hidden=true;
  try {await attachEdit();} catch(error) {$('retryInk').hidden=false;report(error.message);}
}
async function attachEdit() {
  const edit=editing; if(!edit) return;
  report(tr('reader_opening_writing_region'));
  await toolsUI.load();
  edit.slot=visibleSlot(edit.annotation) ?? edit.slot;
  await rpc('editBegin',{token:current.token,annotation:edit.annotation.id,inputHash:edit.annotation.inputHash,
    command:edit.command,slot:edit.slot,viewportWidth:innerWidth,viewportHeight:innerHeight});
  if(editing!==edit) return;
  edit.attached=true;report(tr('reader_writing_with_tool',toolsUI.label()));
}
// Routine queued/saved lines arrive twice per stroke. Each repaint is a panel update, and on
// firmware-ink panels (iReader) a stroke starting during one is aborted, so settle them until the
// pen rests. Failures and warnings stay immediate.
let editStatusTimer;
window.forestReadEditStatus = state => {
  if(!editing || state.token!==current?.token || state.annotation!==editing.annotation.id) return;
  clearTimeout(editStatusTimer);
  if(state.failed || editing.warning) {
    $('retryInk').hidden=!state.failed;
    report(state.failed ? tr('reader_ink_not_saved_yet_retry') : editing.warning);
    return;
  }
  const message=state.pending ? plural('reader_queued_saves',state.pending) : tr('reader_saved_with_tool',toolsUI.label());
  editStatusTimer=setTimeout(() => { if(editing) {$('retryInk').hidden=true;report(message);} }, 1500);
};
window.forestReadEditUnavailable = message => { if(editing) {editing.warning=message;report(message);} };
window.forestReadEditViewportChanged = () => window.forestReadEditUnavailable(tr('reader_screen_size_changed_finish_or_cancel_before_continuing'));
// Single-flight per edit: a second Finish/Cancel tap (e-ink gives late feedback) joins the first
// run instead of racing it into a session the first run already closed.
function finishEdit(cancel) {
  const edit=editing;
  if(!edit) return;
  if(edit.ending!=null && edit.ending!==cancel) return;
  if(edit.finishing) return edit.finishing;
  edit.ending=cancel;
  edit.finishing=(async () => {
    try {
      if(!edit.committed) {await rpc('editEnd',{token:current.token,cancel});edit.committed=true;}
      // Stop input, but retain the last native ink pixels until replacement tiles have decoded.
      if(!edit.frozen) {await rpc('editFreeze',{token:current.token});edit.frozen=true;}
      const saved=await loadAnnotations(rpc,current.token);
      reader.annotations=saved.annotations;
      const location={...reader.location};
      resizePending=false;reader.setEditing(null);await reader.reflow(location);
      await inkSlices.settled();
      if(!edit.detached) {await rpc('editDetach',{token:current.token});edit.detached=true;}
      if(editing===edit) editing=null;
      toolsUI.reset();editChrome(false);reader.reportRects();reflowAfterResize();
      report(cancel ? tr('reader_edit_cancelled_earlier_ink_preserved') : tr('reader_writing_saved')); await rpc('refresh');
    } catch(error) {
      // Nothing terminal was committed: the user may Retry the same ending or switch to the other one.
      if(!edit.committed) {edit.retryEnding=edit.ending;edit.ending=null;}
      if(editing===edit) reader.setEditing(edit.annotation.id);$('retryInk').hidden=false;report(error.message);
    }
    finally { edit.finishing=null; }
  })();
  return edit.finishing;
}
$('finishInk').onclick=run(()=>finishEdit(false));$('cancelInk').onclick=run(()=>finishEdit(true));
$('retryInk').onclick=run(async()=>{
  if(!editing) return;
  if(editing.committed) return finishEdit(editing.ending);
  if(editing.ending==null && editing.retryEnding!=null) {await rpc('editRetry',{token:current.token});return finishEdit(editing.retryEnding);}
  if(editing.ending!=null) {await rpc('editRetry',{token:current.token});return finishEdit(editing.ending);}
  if(await toolsUI.retryLayout()) return;
  if(!editing.attached && editing.ending==null) return attachEdit();
  await rpc('editRetry',{token:current.token});
  if(editing.ending!=null) await finishEdit(editing.ending);
});
let navigationGeneration = 0;
popups.register($('chapters'), { closeButton: $('closeChapters'),
  scrollViewport: () => $('annotationBrowser').hidden ? $('contentsPanel') : $('annotationBrowser'),
  onClose: () => { navigationGeneration++; annotationBrowser.hide(); } });
async function openNavigation(tab) {
  if (!reader.book || opening || editing || selectionUI.pending || reader.selection || annotationNavigation) return;
  reader.stickyOverlay.close();
  const reset = !$('chapters').open, generation = ++navigationGeneration, book = reader.book;
  annotationBrowser.hide();
  for(const name of ['contents', 'annotations']) {
    $(name+'Tab').setAttribute('aria-selected', String(name===tab));
    $(name+'Tab').tabIndex = name===tab ? 0 : -1;
  }
  $('contentsPanel').hidden = tab!=='contents'; $('annotationBrowser').hidden = tab!=='annotations';
  popups.open($('chapters'), { anchor: $('contents') });
  if(tab==='annotations') { annotationBrowser.show(reset); return; }
  $('chapterRows').replaceChildren();
  const rows = [];
  function visit(items, depth = 0) { for (const item of items ?? []) { rows.push({ ...item, depth }); visit(item.subitems, depth + 1); } }
  visit(book.toc);
  if (!rows.length) book.sections.slice(0,1000).forEach((_, index) => rows.push({ label: tr(reader.pdf?'reader_pdf_page_number':'reader_chapter',number(index + 1)), target: { index }, depth: 0 }));
  for (const item of rows.slice(0, 1000)) {
    let target = item.target;
    try { if (!target && item.href != null && !book.isExternal?.(item.href)) target = await book.resolveHref(item.href); } catch { /* Keep malformed entries visible as headings. */ }
    if(generation!==navigationGeneration || book!==reader.book || !$('chapters').open) return;
    const row = text(target ? 'button' : 'h3', item.label || tr('reader_untitled_section')); row.className = target ? 'contentsEntry' : 'contentsGroup';
    row.style.paddingInlineStart = `${10 + Math.min(item.depth, 5) * 14}px`;
    if (target) row.onclick = run(async () => { popups.close($('chapters')); await reader.navigateResolved(target); });
    $('chapterRows').append(row);
  }
}
$('contents').onclick = run(() => openNavigation('contents'));
$('browseAnnotations').onclick = run(() => openNavigation('annotations'));
for(const tab of ['contents', 'annotations']) {
  $(tab+'Tab').onclick = run(() => openNavigation(tab));
  $(tab+'Tab').onkeydown = event => {
    if(!['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) return;
    event.preventDefault();
    const next = event.key==='Home' ? 'contents' : event.key==='End' ? 'annotations' : tab==='contents' ? 'annotations' : 'contents';
    $(next+'Tab').focus(); $(next+'Tab').click();
  };
}
const settings = { fontSize: [12, 64], lineHeight: [1, 3], letterSpacing: [0, 5], wordSpacing: [0, 12], paragraphSpacing: [0, 3] };
$('reading').onclick = () => { if (!current || opening || editing) return; reader.stickyOverlay.close(); if(reader.pdf)return pdfControls.open(); for (const key of Object.keys(settings)) $(key).value = reader.prefs[key]; popups.open($('settings'), { anchor: $('reading') }); };
$('apply').onclick = run(async () => {
  if (!current || editing) return;
  const prefs = { version: 1 };
  for (const [key, [min, max]] of Object.entries(settings)) { const value = Number($(key).value); if (!Number.isFinite(value) || value < min || value > max) throw new Error(tr('reader_reading_setting_out_of_range')); prefs[key] = value; }
  await rpc('preferences', { book: current.book, value: prefs });
  popups.close($('settings')); await reader.setPreferences(prefs); report(tr('reader_reading_settings_applied'));
});
$('refresh').onclick = run(async () => { popups.close($('settings')); await rpc('refresh'); });
window.forestReadSettingsReturned = run(async () => {
  if(!current || editing || opening || selectionUI.pending || reader.selection) return;
  const prefs={...defaults,...await rpc('preferencesCurrent',{book:current.book})};
  if(JSON.stringify(prefs)!==JSON.stringify(reader.prefs)) {await reader.setPreferences(prefs);await refreshReading();}
});
// Deliberate, read-only diagnostics for the isolated host's instrumentation.
window.forestReadState = () => ({ book: reader.bookHash ?? null, location: reader.location ? { section: reader.location.section, offset: reader.location.offset } : null, text: reader.doc?.body?.textContent?.slice(0, 1000), index: reader.index, opening, editing:editing?.annotation.id ?? null, editAttached:editing?.attached ?? false, navigationLocked:reader.navigationLocked, prefs: reader.prefs, annotations: reader.annotations.map(a => ({ id: a.id, inputHash: a.inputHash, width: a.width, height: a.height, anchor: reader.anchorState(a).status })), inkTiles: reader.doc?.querySelectorAll('[data-shared-ink]').length ?? 0, frameScripts: reader.doc?.defaultView?.frameElement?.getAttribute('sandbox') });
nativeLibrary=await rpc('libraryConfig')===true;
const appSettings=await rpc('settingsConfig');
if(appSettings?.enabled) {
  $('appSettings').hidden=false;
  $('appSettings').setAttribute('aria-label',appSettings.label);
  $('appSettings').title=appSettings.label;
}
const resumeBook=await shelves();
let resumeError;
if(resumeBook) {try {await open(resumeBook);} catch(error) {resumeError=error;}}
if(!resumeBook || resumeError) {
  if(nativeLibrary) await $('library').onclick();else popups.open($('shelves'), { anchor: $('library') });
  report(resumeError ? tr('reader_previous_book_could_not_be_opened_stored_data_preserved') : tr('reader_shared_library_ready'));
}
// Do not advertise readiness while startup can still open a shelf over a requested book.
window.forestReadOpen = open;
