import { tr } from './reader-locale.js';
import { createStickyOverlay } from './sticky-overlay.js';

export function setupSharedStickies(reader, {rpc,current,editing,beginEdit,correct,report,popups,anchorButton}) {
  reader.contextualHold=true;
  const dialog=document.createElement('dialog');dialog.id='documentContext';dialog.className='anchoredPopup popupCompact';
  const heading=document.createElement('div');heading.className='menuHeading';
  const title=document.createElement('strong');title.textContent=tr('reader_document_actions');heading.append(title);
  const close=document.createElement('button');close.textContent='×';close.setAttribute('aria-label',tr('reader_close_document_actions'));heading.append(close);
  const message=document.createElement('p');message.setAttribute('role','status');dialog.append(heading,message);document.body.append(dialog);
  const buttons=[];
  const button=(key,action)=>{const b=document.createElement('button');b.textContent=tr(key);b.onclick=()=>void run(action);dialog.append(b);buttons.push(b);return b;};
  let context=null,intent=null,moving=null,running=false;
  popups.register(dialog,{closeButton:close,canClose:()=>!intent,onClose:()=>{context=null;}});
  async function run(action) {
    if(running || editing() || !current())return;
    running=true;buttons.forEach(b=>b.disabled=true);close.disabled=true;
    try {await action();} catch(e) {
      if(e.code==='anchor_changed'){intent=null;moving=null;}
      message.textContent=e.message;report(e.message);
    }
    finally {running=false;buttons.forEach(b=>b.disabled=false);close.disabled=false;}
  }
  const add=button('reader_add_sticky_note',async()=>{
    if(!context && !intent)return;
    intent??={token:current().token,command:crypto.randomUUID(),anchor:context.anchor,height:reader.defaultAnnotationHeight(10000)};
    if(intent.token!==current().token)throw Error(tr('reader_book_could_not_be_opened'));
    const value=await rpc('selectionCommit',intent),annotation={...value,strokes:[]};
    reader.annotations=reader.annotations.filter(a=>a.id!==annotation.id);reader.annotations.push(annotation);
    intent=null;popups.close(dialog);reader.stickyOverlay.open(annotation);
    await beginEdit({annotation});
  });
  const highlight=button('reader_highlight',()=>{
    const a=context.anchor;popups.close(dialog);reader.propose(a.start,a.end);
  });
  const zoom=button('reader_image_zoom',()=>{
    const image=context.image;popups.close(dialog);reader.emit('imagezoom',image);
  });
  const moveHere=button('reader_move_sticky_here',async()=>{
    const old=moving;if(!old || old.token!==current().token)return;
    intent??={token:old.token,command:crypto.randomUUID(),annotation:old.annotation.id,expected:old.annotation.anchor,inputHash:old.annotation.inputHash,anchor:context.anchor};
    const value=await rpc('adjustHighlight',intent),annotation={...value,strokes:[]};
    reader.annotations=reader.annotations.map(a=>a.id===annotation.id?annotation:a);moving=null;intent=null;popups.close(dialog);
    reader.stickyOverlay.open(annotation);await rpc('refresh');
  });
  const cancelMove=button('reader_cancel_move',()=>{moving=null;intent=null;popups.close(dialog);});
  const deleteNote=button('reader_delete_sticky_note',async()=>{
    intent??={token:current().token,annotation:context.annotation.id,command:crypto.randomUUID()};
    await rpc('deleteAnnotation',intent);
    reader.annotations=reader.annotations.filter(a=>a.id!==intent.annotation);intent=null;popups.close(dialog);reader.stickyOverlay.close();await rpc('refresh');
  });
  function show(detail) {
    if(editing() || running)return;
    context=detail;intent=null;message.textContent='';
    add.hidden=highlight.hidden=zoom.hidden=moveHere.hidden=cancelMove.hidden=deleteNote.hidden=true;
    if(detail.annotation) {deleteNote.hidden=false;message.textContent=tr('reader_delete_sticky_confirmation');}
    else if(moving?.token===current()?.token) {moveHere.hidden=cancelMove.hidden=false;}
    else {moving=null;add.hidden=false;highlight.hidden=detail.anchor.target.type!=='text';zoom.hidden=!detail.image;}
    popups.open(dialog,{anchor:anchorButton});
  }
  reader.addEventListener('documentcontext',({detail})=>{
    const element=detail.target?.closest('img')??detail.target?.closest('svg')?.querySelector('image');
    const src=element?.currentSrc||element?.src||element?.href?.baseVal;
    let image;
    if(!reader.pdf && typeof src==='string') {
      const url=new URL(src,detail.doc.baseURI);
      if(['blob:','data:'].includes(url.protocol))image={src:url.href,alt:element.getAttribute('alt')||tr('reader_book_image')};
    }
    show({...detail,image});
  });
  reader.stickyOverlay=createStickyOverlay(reader,{edit:beginEdit,correct,report,
    move:annotation=>{moving={token:current().token,annotation};report(tr('reader_hold_to_move_sticky'));},
    remove:annotation=>show({annotation})});
  return {get pending(){return running || !!intent;}};
}
