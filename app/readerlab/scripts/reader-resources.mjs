// Android resources are the only authored reader dictionary. Generated files live in build/.
import { readFile, writeFile, mkdir } from 'node:fs/promises';
export const resourceFile = new URL('../../notes/src/main/res/values/reader_chrome.xml', import.meta.url);
function decode(value) {
  if (/<[^>]+>/.test(value)) throw new Error('Reader resources must be plain text, not markup');
  return value.replace(/&(#x[\da-f]+|#\d+|amp|lt|gt|quot|apos);/gi, (_, entity) => {
    if (entity.startsWith('#')) return String.fromCodePoint(parseInt(entity.slice(entity[1] === 'x' ? 2 : 1), entity[1] === 'x' ? 16 : 10));
    return { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" }[entity];
  }).replace(/\\([ntr'"\\])/g, (_, c) => ({ n: '\n', t: '\t', r: '\r' }[c] ?? c));
}
export function parseReaderResources(xml) {
  const strings = {}, plurals = {}, seen = new Set();
  const source = xml.replace(/<!--[^]*?-->/g, '').replace(/<\/?resources>/g, '').trim();
  let end = 0;
  for (const match of source.matchAll(/<(string|plurals) name="(reader_[a-z0-9_]+)"(?: translatable="false")?>([^]*?)<\/\1>/g)) {
    if (source.slice(end, match.index).trim() || seen.has(match[2])) throw new Error('Invalid or duplicate reader resource');
    const [, type, key, body] = match; seen.add(key); end = match.index + match[0].length;
    if (type === 'string') strings[key] = decode(body);
    else {
      const forms = {}; let offset = 0;
      for (const item of body.matchAll(/<item quantity="(zero|one|two|few|many|other)">([^]*?)<\/item>/g)) {
        if (body.slice(offset, item.index).trim() || forms[item[1]]) throw new Error(`Invalid plural ${key}`);
        forms[item[1]] = decode(item[2]); offset = item.index + item[0].length;
      }
      if (!forms.other || body.slice(offset).trim()) throw new Error(`Missing plural fallback ${key}`);
      plurals[key] = forms;
    }
  }
  if (!seen.size || source.slice(end).trim()) throw new Error('Unsupported reader resource syntax');
  return { locale: 'en', direction: 'ltr', strings, plurals };
}
export async function generateReaderResources(root) {
  const resources = parseReaderResources(await readFile(resourceFile, 'utf8'));
  await mkdir(root, { recursive: true });
  await writeFile(new URL('reader-strings.js', root), `// Generated from Android reader_chrome.xml. Do not edit.\nexport default ${JSON.stringify(resources)};\n`);
  await writeFile(new URL('reader-strings.json', root), JSON.stringify(resources));
}
