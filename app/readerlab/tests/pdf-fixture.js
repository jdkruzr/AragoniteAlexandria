import {createHash} from 'node:crypto';

// Small synthetic PDF with two portrait/landscape pages and an outline. Optional
// standard password encryption is generated here; no third-party book is copied.
const padding=Buffer.from('28bf4e5e4e758a4164004e56fffa01082e2e00b6d0683e802f0ca9fe6453697a','hex');
const pad=s=>Buffer.concat([Buffer.from(s,'latin1'),padding]).subarray(0,32);
const md5=b=>createHash('md5').update(b).digest();
function rc4(key,bytes){
  const state=Array.from({length:256},(_,i)=>i);let j=0;
  for(let i=0;i<256;i++){j=(j+state[i]+key[i%key.length])&255;[state[i],state[j]]=[state[j],state[i]];}
  let i=0;j=0;return Buffer.from([...bytes].map(b=>{i=(i+1)&255;j=(j+state[i])&255;[state[i],state[j]]=[state[j],state[i]];return b^state[(state[i]+state[j])&255];}));
}
export function pdfFixture(password=null,{rotated=false,scanned=false}={}) {
  const id=Buffer.from('00112233445566778899aabbccddeeff','hex');let key,owner,user;
  if(password!==null){owner=rc4(md5(pad('owner-only')).subarray(0,5),pad(password));const perms=Buffer.alloc(4);perms.writeInt32LE(-4);key=md5(Buffer.concat([pad(password),owner,perms,id])).subarray(0,5);user=rc4(key,padding);}
  const encrypt=(bytes,n)=>{const number=Buffer.from([n&255,(n>>8)&255,(n>>16)&255,0,0]);return key?rc4(md5(Buffer.concat([key,number])).subarray(0,10),bytes):bytes;};
  const literal=(s,n)=>'<'+encrypt(Buffer.from(s,'latin1'),n).toString('hex')+'>';
  const stream=(s,n,extra='')=>{const bytes=encrypt(Buffer.from(s,'latin1'),n);return Buffer.concat([Buffer.from(`<< /Length ${bytes.length} ${extra} >>\nstream\n`),bytes,Buffer.from('\nendstream')]);};
  const objects=[
    '<< /Type /Catalog /Pages 2 0 R /Outlines 8 0 R >>',
    '<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>',
    `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 500] ${rotated?'/Rotate 90':''} /Resources << /Font << /F1 5 0 R >> ${scanned?'/XObject << /Im1 10 0 R >>':''} >> /Contents 6 0 R >>`,
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 500 300] /Resources << /Font << /F1 5 0 R >> >> /Contents 7 0 R >>',
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
    stream(scanned?'q 100 0 0 100 30 30 cm /Im1 Do Q':'BT /F1 20 Tf 25 450 Td (NO PANCAKES) Tj ET',6),
    stream('BT /F1 20 Tf 25 250 Td (Landscape Marmalade) Tj ET',7),
    '<< /Type /Outlines /First 9 0 R /Last 9 0 R /Count 1 >>',
    `<< /Title ${literal('Marmalade Chapter',9)} /Parent 8 0 R /Dest [4 0 R /Fit] >>`,
  ];
  if(scanned)objects.push(stream('000000ffffffffffff000000>',10,'/Type /XObject /Subtype /Image /Width 2 /Height 2 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /ASCIIHexDecode'));
  if(key)objects.push(`<< /Filter /Standard /V 1 /R 2 /O <${owner.toString('hex')}> /U <${user.toString('hex')}> /P -4 >>`);
  const chunks=[Buffer.from('%PDF-1.4\n')],offsets=[0];let size=chunks[0].length;
  objects.forEach((body,i)=>{offsets.push(size);const value=Buffer.concat([Buffer.from(`${i+1} 0 obj\n`),Buffer.isBuffer(body)?body:Buffer.from(body),Buffer.from('\nendobj\n')]);chunks.push(value);size+=value.length;});
  chunks.push(Buffer.from(`xref\n0 ${objects.length+1}\n0000000000 65535 f \n${offsets.slice(1).map(n=>String(n).padStart(10,'0')+' 00000 n \n').join('')}trailer\n<< /Size ${objects.length+1} /Root 1 0 R ${key?`/Encrypt ${objects.length} 0 R`:''} /ID [<${id.toString('hex')}> <${id.toString('hex')}>] >>\nstartxref\n${size}\n%%EOF\n`));
  return Buffer.concat(chunks);
}
