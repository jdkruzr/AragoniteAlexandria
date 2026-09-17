import fallback from './reader-strings.js';

let catalog = fallback;
let numbers = new Intl.NumberFormat('en');
let percentages = new Intl.NumberFormat('en', { style: 'percent', maximumFractionDigits: 0 });
let quantities = new Intl.PluralRules('en');
const format = (template, args) => template.replace(/%(?:(\d+)\$s|%)/g, (match, index) => index ? String(args[Number(index) - 1] ?? match) : '%');
export const number = value => numbers.format(value);
export const percent = value => percentages.format(value / 100);
export const tr = (key, ...args) => {
  const template = catalog.strings[key] ?? fallback.strings[key];
  if (typeof template !== 'string') throw new Error(`Unknown reader string: ${key}`);
  return format(template, args);
};
export const plural = (key, count, ...args) => {
  const forms = catalog.plurals[key] ?? fallback.plurals[key];
  if (!forms?.other) throw new Error(`Unknown reader plural: ${key}`);
  return format(forms[quantities.select(count)] ?? forms.other, [number(count), ...args]);
};
export function setLocale(value) {
  // Only known resource names enter the catalog; strings never become HTML or code.
  const pick = (keys, source) => Object.fromEntries(Object.keys(keys).filter(key => typeof source?.[key] === 'string').map(key => [key, source[key]]));
  const locale = value?.locale || 'en';
  numbers = new Intl.NumberFormat(locale);
  percentages = new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 0 });
  quantities = new Intl.PluralRules(locale);
  catalog = { locale, direction: value?.direction === 'rtl' ? 'rtl' : 'ltr', strings: pick(fallback.strings, value?.strings), plurals: {} };
  for (const key of Object.keys(fallback.plurals)) {
    const forms = pick({zero:0,one:0,two:0,few:0,many:0,other:0}, value?.plurals?.[key]);
    if (forms.other) catalog.plurals[key] = forms;
  }
}
export function applyLocale(root = document) {
  // Do not change book frames: their language and direction belong to the publication.
  root.documentElement?.setAttribute('lang', catalog.locale);
  root.documentElement?.setAttribute('dir', catalog.direction);
  for (const element of root.querySelectorAll('[data-i18n]')) element.textContent = tr(element.dataset.i18n);
  for (const attribute of ['aria-label', 'title', 'alt', 'placeholder', 'label']) {
    for (const element of root.querySelectorAll(`[data-i18n-${attribute}]`)) element.setAttribute(attribute, tr(element.getAttribute(`data-i18n-${attribute}`)));
  }
}
export async function configureLocale(rpc) {
  try {
    const value = await rpc('localeConfig');
    if (value?.strings) {
      const rules = new Intl.PluralRules(value.locale), samples = {};
      // Ask Android for each category using an actual integer of this locale, not
      // fixed English sample counts ("few" is not universally three).
      for (const count of [...Array(201).keys(), 1000, 10000, 100000, 1000000]) samples[rules.select(count)] ??= count;
      samples.other ??= 0; // Some locales reserve "other" for non-integers; UI counts are integers.
      const forms = await rpc('localeQuantities', { samples });
      setLocale({ ...value, plurals: forms ?? {} });
    }
  } catch {
    // Translation availability must not prevent opening the user's library.
    // This fallback grants no new bridge capability and changes no book data.
    setLocale(fallback);
    console.warn('Reader locale unavailable; using packaged default');
  }
  applyLocale();
}
