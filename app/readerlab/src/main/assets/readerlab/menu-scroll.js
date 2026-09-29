import { tr } from './reader-locale.js';

// Keep the dialog itself as the scroll/focus owner; arrows are fixed inside its border.
export function createMenuScrollHints(dialog, scrollViewport = () => dialog) {
  let viewport = dialog;
  const buttons = [-1, 1].map(direction => {
    const button = document.createElement('button');
    button.type = 'button'; button.className = 'menuScrollHint'; button.hidden = true;
    button.dataset.direction = String(direction);
    button.textContent = direction < 0 ? '▲' : '▼';
    button.setAttribute('aria-label', tr(direction < 0 ? 'reader_menu_scroll_up' : 'reader_menu_scroll_down'));
    button.onclick = () => {
      viewport.scrollTop += direction * Math.max(1, viewport.clientHeight * .6);
      update();
    };
    dialog.append(button); return button;
  });
  let active = false, frame, inset = 0;
  const resize = new ResizeObserver(schedule);
  const mutations = new MutationObserver(records => {
    if (records.some(r => !buttons.some(b => b === r.target || b.contains(r.target)) &&
        !(r.type === 'attributes' && (r.target === dialog || r.target === viewport) && ['style', 'class'].includes(r.attributeName)))) {
      observeChildren(); schedule();
    }
  });
  function observeChildren() {
    resize.disconnect(); resize.observe(dialog);
    for (const child of dialog.children) if (!buttons.includes(child)) resize.observe(child);
    if (viewport !== dialog) for (const child of viewport.children) resize.observe(child);
  }
  function schedule() {
    if (!active) return;
    cancelAnimationFrame(frame); frame = requestAnimationFrame(update);
  }
  function update() {
    if (!active || !dialog.open) return;
    const next = scrollViewport();
    if (next !== viewport) {
      viewport.classList.remove('menuHasScrollHints'); inset = 0; viewport = next;
      rememberPadding(); observeChildren();
    }
    const style = getComputedStyle(dialog);
    const strip = parseFloat(style.getPropertyValue('--menu-scroll-strip-height'));
    const overflow = viewport.scrollHeight - 2 * inset > viewport.clientHeight + 1;
    inset = overflow ? strip : 0;
    viewport.classList.toggle('menuHasScrollHints', overflow);
    const r = viewport.getBoundingClientRect(), border = parseFloat(getComputedStyle(viewport).borderTopWidth);
    for (const [i, button] of buttons.entries()) {
      const available = i === 0 ? viewport.scrollTop > 1 : viewport.scrollTop + viewport.clientHeight < viewport.scrollHeight - 1;
      button.hidden = !overflow || !available;
      Object.assign(button.style, { left: `${r.left + border}px`, width: `${r.width - 2 * border}px`,
        top: `${i === 0 ? r.top + border : r.bottom - border - strip}px` });
    }
  }
  function rememberPadding() {
    const style = getComputedStyle(viewport);
    viewport.style.setProperty('--menu-original-padding-top', style.paddingTop);
    viewport.style.setProperty('--menu-original-padding-bottom', style.paddingBottom);
  }
  dialog.addEventListener('scroll', schedule, { passive: true, capture: true });
  return {
    start() {
      active = true;
      viewport = scrollViewport(); rememberPadding();
      buttons.forEach((b, i) => b.setAttribute('aria-label', tr(i === 0 ? 'reader_menu_scroll_up' : 'reader_menu_scroll_down')));
      observeChildren(); mutations.observe(dialog, { subtree: true, childList: true, characterData: true, attributes: true });
      update();
    },
    update: schedule,
    stop() {
      active = false; cancelAnimationFrame(frame); resize.disconnect(); mutations.disconnect();
      buttons.forEach(b => { b.hidden = true; });
      viewport.classList.remove('menuHasScrollHints'); inset = 0;
    },
  };
}
