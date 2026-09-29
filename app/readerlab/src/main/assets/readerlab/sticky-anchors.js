import { TextIndex } from './anchors.js';

export const isSticky = anchor => anchor?.version === 2 && anchor.presentation === 'sticky';
export const bookImages = doc => [...doc.querySelectorAll('img,svg image')].filter(e => !e.closest('[data-lab-generated]'));
export function stickyAt(reader, doc, x, y, target) {
  const source = new TextIndex(doc), hit = reader.hit(x, y, source);
  const base = {version:2,presentation:'sticky',section:reader.index,start:0,end:0,quote:'',prefix:'',suffix:''};
  if (hit != null && hit < source.text.length && source.rects(hit, hit + 1).some(r => x >= r.left-16 && x <= r.right+16 && y >= r.top-16 && y <= r.bottom+16)) {
    const words = source.words(hit, hit+1);
    return {...source.anchor(reader.index,words.start,words.end),version:2,presentation:'sticky',target:{type:'text'}};
  }
  const image = target.closest('img') ?? target.closest('svg')?.querySelector('image');
  const index = image ? bookImages(doc).indexOf(image) : -1;
  return {...base,target:index>=0?{type:'image',index}:{type:'section'}};
}
export function stickyBounds(source, anchor) {
  if (anchor.target?.type === 'text') return source.resolve({...anchor,version:1});
  if (anchor.target?.type === 'image' && !bookImages(source.doc)[anchor.target.index]) throw Error('Original Image Unavailable');
  if (!['image','section','page'].includes(anchor.target?.type)) throw Error('Sticky Target Unavailable');
  return {start:0,end:0};
}
