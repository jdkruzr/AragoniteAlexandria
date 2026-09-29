import {tr,number} from './reader-locale.js';

export function setupPdfControls(reader,{popups,anchor,report,refresh,promptVisibility=async()=>{}}) {
  const make=(tag,key)=>{const e=document.createElement(tag);if(key)e.textContent=tr(key);return e;};
  const dialog=make('dialog');dialog.id='pdfOptions';dialog.className='anchoredPopup popupWide';
  const heading=make('div');heading.className='menuHeading';heading.append(make('strong','reader_pdf_controls'));
  const close=make('button');close.textContent='×';close.setAttribute('aria-label',tr('reader_close_pdf_controls'));heading.append(close);dialog.append(heading);
  const body=make('div');body.className='menuFormBody';
  const actions=make('div');actions.className='menuFormActions';
  const safe=fn=>async()=>{try{await fn();}catch(e){report(e.message);}};
  for(const [value,key] of [['page','reader_fit_page'],['width','reader_fit_width']]) {
    const b=make('button',key);b.onclick=safe(async()=>{popups.close(dialog);await reader.pdf.setFit(value);await refresh();});actions.append(b);
  }
  const pageLabel=make('label','reader_go_to_page');pageLabel.className='compactSettings';
  const page=make('input');page.type='number';page.min='1';page.step='1';pageLabel.append(page);page.setAttribute('aria-label',tr('reader_go_to_page'));
  const go=make('button','reader_go');go.onclick=safe(async()=>{
    const n=Number(page.value);if(!Number.isInteger(n)||n<1||n>reader.pdf.pages)throw Error(tr('reader_pdf_invalid_page'));
    popups.close(dialog);await reader.navigateResolved({index:n-1});
  });pageLabel.append(go);
  const searchLabel=make('label','reader_find_in_pdf');const query=make('input');query.type='search';query.maxLength=256;query.setAttribute('aria-label',tr('reader_find_in_pdf'));searchLabel.append(query);
  const find=make('button','reader_search');const state=make('p');state.setAttribute('role','status');const results=make('div');results.className='penuBody';
  body.append(actions,pageLabel,searchLabel,find,state,results);dialog.append(body);document.body.append(dialog);
  let generation=0;
  popups.register(dialog,{closeButton:close,onClose:()=>generation++});
  find.onclick=safe(async()=>{
    const epoch=++generation,pdf=reader.pdf;results.replaceChildren();state.textContent=tr('reader_searching');
    const current=()=>dialog.open&&epoch===generation&&reader.pdf===pdf;
    try {
      let count=0;
      await pdf.search(query.value,hit=>{
        if(!current())return;count++;
        const row=make('button');row.className='contentsEntry';row.textContent=tr('reader_pdf_search_result',number(hit.index+1),hit.text);
        row.onclick=safe(async()=>{popups.close(dialog);await reader.navigateResolved({index:hit.index});});results.append(row);
      },current);
      if(current())state.textContent=tr(count>=100?'reader_pdf_first_100_results':count?'reader_pdf_search_finished':'reader_pdf_no_text_matches');
    }catch(e){if(current())state.textContent=e.message;}
  });
  query.onkeydown=e=>{if(e.key==='Enter')find.click();};

  const password=make('dialog');password.id='pdfPassword';password.className='anchoredPopup popupWide';
  const passwordHeading=make('div');passwordHeading.className='menuHeading';
  const title=make('strong','reader_pdf_password');title.id='pdfPasswordTitle';passwordHeading.append(title);
  password.setAttribute('aria-labelledby',title.id);
  const passwordBody=make('div');passwordBody.className='menuFormBody';
  const hint=make('p');hint.id='pdfPasswordHint';hint.setAttribute('role','status');
  const input=make('input');input.type='password';input.autocomplete='off';input.maxLength=256;input.setAttribute('aria-label',tr('reader_pdf_password'));input.setAttribute('aria-describedby',hint.id);
  const unlock=make('button','reader_unlock_pdf'),cancel=make('button','reader_cancel_edit');
  const passwordActions=make('div');passwordActions.className='menuFormActions';passwordActions.append(unlock,cancel);
  const help=make('p','reader_pdf_password_scope');help.className='menuFormHelp';
  passwordBody.append(hint,input,passwordActions,help);password.append(passwordHeading,passwordBody);document.body.append(password);
  let answer;
  popups.register(password,{closeButton:cancel,onClose:()=>{input.value='';input.blur();void promptVisibility(false).catch(e=>report(e.message));answer?.(null);answer=null;}});
  reader.requestPdfPassword=async incorrect=>{
    await promptVisibility(true);
    return new Promise(resolve=>{
    hint.textContent=tr(incorrect?'reader_pdf_wrong_password':'reader_pdf_enter_password');input.value='';
    popups.open(password,{anchor});answer=resolve;input.focus();
    });
  };
  unlock.onclick=()=>{const value=input.value,resolve=answer;answer=null;popups.close(password);resolve?.(value);};
  input.onkeydown=e=>{if(e.key==='Enter')unlock.click();};
  return {cancelPassword(){if(password.open)popups.close(password);},open(){if(!reader.pdf)return;page.value=reader.index+1;page.max=reader.pdf.pages;results.replaceChildren();state.textContent='';popups.open(dialog,{anchor});}};
}
