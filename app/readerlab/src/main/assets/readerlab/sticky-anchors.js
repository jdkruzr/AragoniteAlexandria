import { TextIndex } from './anchors.js';

export const isSticky = anchor => anchor?.version === 2 && anchor.presentation === 'sticky';
export const bookImages = doc => [...doc.querySelectorAll('img,svg image')].filter(e => !e.closest('[data-lab-generated]'));
// A held image anchors to that image. Anywhere else, the note anchors to the nearest word: a finger
// on e-ink lands between lines, past a line end or in the margin far more often than squarely on a
// glyph, and a whole-section anchor puts the marker at the top of the chapter. Section only when the
// visible page has no text at all.
export function stickyAt(reader, doc, x, y, target) {
  const base = {version:2,presentation:'sticky',section:reader.index,start:0,end:0,quote:'',prefix:'',suffix:''};
  const image = target.closest('img') ?? target.closest('svg')?.querySelector('image');
  const index = image ? bookImages(doc).indexOf(image) : -1;
  if (index >= 0) return {...base,target:{type:'image',index}};
  const source = new TextIndex(doc), hit = nearestText(reader, doc, source, x, y);
  if (hit == null) return {...base,target:{type:'section'}};
  const words = source.words(hit, hit+1);
  return {...source.anchor(reader.index,words.start,words.end),version:2,presentation:'sticky',target:{type:'text'}};
}
/** Text position at the point, else at the closest probe point in widening rings (visible page only). */
function nearestText(reader, doc, source, x, y) {
  if (!source.text.length) return null;
  const view = doc.defaultView, valid = hit => hit != null && hit < source.text.length && /\S/.test(source.text[hit] ?? '');
  const at = (px, py) => { const hit = reader.hit(px, py, source); return valid(hit) ? hit : null; };
  const direct = at(x, y);
  if (direct != null) return direct;
  // Probe only what is on screen: the book iframe spans many pages side by side, so clip to the
  // reader host's rectangle in the iframe's coordinates, never into a neighbouring page.
  const frame = view.frameElement?.getBoundingClientRect(), host = reader.host?.getBoundingClientRect();
  const [left, right, top, bottom] = frame && host
    ? [host.left - frame.left, host.right - frame.left, host.top - frame.top, host.bottom - frame.top]
    : [0, view.innerWidth, 0, view.innerHeight];
  for (let radius = 12; radius <= 480; radius += 12) {
    let best = null, distance = Infinity;
    for (let step = 0; step < 16; step++) {
      const angle = step * Math.PI / 8, px = x + Math.cos(angle) * radius, py = y + Math.sin(angle) * radius;
      if (px < left || px > right || py < top || py > bottom) continue;
      const hit = at(px, py);
      if (hit == null) continue;
      const box = source.rects(hit, hit + 1)[0];
      const d = box ? Math.hypot(Math.max(box.left - x, 0, x - box.right), Math.max(box.top - y, 0, y - box.bottom)) : radius;
      if (d < distance) { best = hit; distance = d; }
    }
    if (best != null) return best;
  }
  return null;
}
export function stickyBounds(source, anchor) {
  if (anchor.target?.type === 'text') return source.resolve({...anchor,version:1});
  if (anchor.target?.type === 'image' && !bookImages(source.doc)[anchor.target.index]) throw Error('Original Image Unavailable');
  if (!['image','section','page'].includes(anchor.target?.type)) throw Error('Sticky Target Unavailable');
  return {start:0,end:0};
}
