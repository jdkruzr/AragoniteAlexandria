import { tr, number } from './reader-locale.js';
import { TextIndex } from './anchors.js';
import { isSticky, bookImages } from './sticky-anchors.js';

// App-owned overlay: no elements are inserted into the book's flow, and all ink
// retains the same canonical width/height used by ordinary handwriting regions.
export function createStickyOverlay(reader, { edit, correct, move, remove, report }) {
  const layer=document.createElement('div');layer.className='stickyLayer';reader.host.append(layer);
  const markers=document.createElement('div');markers.className='stickyMarkers';layer.append(markers);
  const picker=document.createElement('section');picker.className='stickyPicker';picker.hidden=true;layer.append(picker);
  const hidePicker=()=>{picker.hidden=true;picker.replaceChildren();reader.emit('navigationlock');};
  function pick(group) {
    book=reader.bookHash;
    picker.replaceChildren();picker.hidden=false;
    const close=document.createElement('button');close.textContent=tr('reader_close_sticky_note');close.onclick=hidePicker;picker.append(close);
    group.forEach((a,i)=>{
      const choice=document.createElement('button');choice.textContent=tr('reader_sticky_note')+' '+number(i+1)+(a.anchor.quote?`: ${a.anchor.quote}`:'');
      choice.onclick=()=>{hidePicker();open(a);};picker.append(choice);
    });reader.emit('navigationlock');
  }
  const card=document.createElement('section');card.className='stickyCard';card.hidden=true;layer.append(card);
  const bar=document.createElement('div');bar.className='stickyBar';card.append(bar);
  const heading=document.createElement('strong');heading.textContent=tr('reader_sticky_note');bar.append(heading);
  const button=(key,action,label) => {
    const b=document.createElement('button');b.textContent=label??tr(key);b.title=tr(key);b.setAttribute('aria-label',tr(key));
    b.onclick=()=>void Promise.resolve().then(action).catch(e=>report(e.message));bar.append(b);return b;
  };
  const draw=button('reader_edit_handwriting',()=>edit({annotation:selected(),slot:reader.slotRect(slot)}),'✎');
  const text=button('reader_edit_transcription',()=>correct(id),'T');
  const reposition=button('reader_move_sticky_note',()=>{const a=selected();close();move(a);},'↔');
  const trash=button('reader_delete_sticky_note',()=>remove(selected()),'⌫');
  const previous=button('reader_previous_writing_area',()=>page(-1),'▲');
  const next=button('reader_next_writing_area',()=>page(1),'▼');
  const dismiss=button('reader_close_sticky_note',()=>close(),'×');
  const slot=document.createElement('div');slot.className='stickyInk';card.append(slot);
  let id=null,book=null,start=0,end=0;
  const selected=()=>reader.annotations.find(a=>a.id===id);
  function close() {
    if(reader.editingId)return;
    hidePicker();
    id=null;card.hidden=true;slot.removeAttribute('data-annotation');reader.reportRects();reader.emit('navigationlock');
    if(reader.stickyDeferredReflow){reader.stickyDeferredReflow=false;void reader.reflow().catch(e=>report(e.message));}
  }
  function open(annotation,canvasY=0) {
    if(reader.editingId)return;
    hidePicker();
    id=annotation.id;book=reader.bookHash;start=Math.max(0,Number(canvasY)||0);update();reader.reportRects();reader.emit('navigationlock');
  }
  function page(direction) {
    if(reader.editingId)return;
    start=direction>0?end:Math.max(0,start-(end-start));update();reader.reportRects();
  }
  function update() {
    if(!picker.hidden && book!==reader.bookHash)hidePicker();
    const viewport=reader.host.getBoundingClientRect();
    markers.replaceChildren();
    if(reader.doc && !reader.editingId && !id) {
      const source=new TextIndex(reader.doc), outer=reader.doc.defaultView.frameElement?.getBoundingClientRect()??{x:viewport.x,y:viewport.y};
      const placed=[];
      for(const a of reader.annotations.filter(a=>isSticky(a.anchor)&&a.anchor.section===reader.index)) {
        try {
          const state=reader.resolveAnnotation(a,source);if(state.status!=='resolved')continue;
          const type=a.anchor.target.type;
          const r=type==='page'?reader.pdf?.anchorRect(a.anchor):type==='text'?source.rects(state.bounds.start,state.bounds.end)[0]
            :type==='image'?bookImages(reader.doc)[a.anchor.target.index]?.getBoundingClientRect()
            :reader.doc.body.getBoundingClientRect();
          if(!r)continue;
          let x=outer.x+r.x-viewport.x,y=outer.y+r.y-viewport.y;
          if(x < -16 || x > viewport.width || y < -32 || y > viewport.height)continue;
          x=Math.max(2,Math.min(viewport.width-36,x));y=Math.max(2,Math.min(viewport.height-36,y));
          // Pack inward, including upward from the bottom edge. Never wrap below
          // the clipped viewport. If all slots are occupied, offer a note picker.
          const free=(x,y)=>!placed.some(p=>Math.abs(p.x-x)<34&&Math.abs(p.y-y)<34);
          if(!free(x,y)) {
            let best=null,distance=Infinity;
            for(let cy=2;cy<=viewport.height-34;cy+=36)for(let cx=2;cx<=viewport.width-34;cx+=36) {
              const d=(cx-x)**2+(cy-y)**2;
              if(d<distance&&free(cx,cy)){best={x:cx,y:cy};distance=d;}
            }
            if(best){x=best.x;y=best.y;}
            else {
              const nearest=placed.reduce((a,b)=>(a.x-x)**2+(a.y-y)**2<(b.x-x)**2+(b.y-y)**2?a:b);
              nearest.notes.push(a);continue;
            }
          }
          placed.push({x,y,notes:[a]});
        } catch { /* Unresolved stays available through the annotation browser. */ }
      }
      for(const {x,y,notes} of placed) {
          const a=notes[0];
          const marker=document.createElement('button');marker.className='stickyMarker';marker.textContent='▣';marker.dataset.sticky=a.id;
          marker.title=tr('reader_sticky_note')+(a.anchor.quote?`: ${a.anchor.quote}`:'');marker.setAttribute('aria-label',marker.title);
          if(notes.length>1){marker.textContent=number(notes.length);marker.setAttribute('aria-label',tr('reader_sticky_group',number(notes.length)));}
          Object.assign(marker.style,{left:`${x}px`,top:`${y}px`});marker.onclick=()=>notes.length>1?pick(notes):open(a);markers.append(marker);
      }
    }
    const a=selected();
    if(!id)return;
    if(!a || book!==reader.bookHash) {id=null;card.hidden=true;slot.removeAttribute('data-annotation');return;}
    card.hidden=false;
    const width=Math.max(1,viewport.width-20), scale=width/a.width;
    const capacity=Math.max(1,viewport.height-bar.offsetHeight-28)/scale;
    start=Math.max(0,Math.min(start,Math.max(0,a.height-1)));end=Math.min(a.height,start+capacity);
    Object.assign(slot.style,{height:`${Math.max(1,(end-start)*scale)}px`});
    slot.dataset.annotation=a.id;slot.dataset.start=start;slot.dataset.end=end;
    heading.textContent=tr('reader_sticky_note');
    for(const b of [draw,text,reposition,trash,dismiss]) b.disabled=!!reader.editingId;
    previous.disabled=!!reader.editingId||start<=0;next.disabled=!!reader.editingId||end>=a.height;
    previous.hidden=next.hidden=a.height<=capacity;
    card.setAttribute('aria-label',tr('reader_sticky_note'));
  }
  return {open,close,update,get active(){return !!id||!picker.hidden;},slots:()=>id&&!card.hidden?[slot]:[]};
}
