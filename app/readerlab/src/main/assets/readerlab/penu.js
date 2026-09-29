import { tr, number } from './reader-locale.js';
export function createPenu($, { onChange, rememberedWidth, taper, onTaperChange }) {
const widthValues = [15, 24, 30, 35, 42, 50, 70, 100, 140];
let taperSection;
const taperButtons = [];
function syncPenChoice() {
  $('activePenName').textContent = $('pen').selectedOptions[0].textContent;
  for (const button of $('widthPresets').querySelectorAll('button')) button.setAttribute('aria-pressed', String(Number(button.dataset.width) === Number($('width').value)));
  for (const button of $('penGroups').querySelectorAll('button')) button.setAttribute('aria-pressed', String(button.dataset.pen === $('pen').value));
  if (taperSection) {
    taperSection.hidden = $('pen').value !== 'FOUNTAIN';
    for (const { button, side, level } of taperButtons) button.setAttribute('aria-pressed', String(taper()[side] === level));
  }
}
if (taper && onTaperChange) {
  taperSection = document.createElement('section'); taperSection.id = 'fountainTaper'; taperSection.className = 'penuBody';
  const levels = ['reader_taper_off', 'reader_taper_short', 'reader_taper_medium', 'reader_taper_long'];
  for (const [side, label] of [['start', 'reader_start_taper'], ['end', 'reader_end_taper']]) {
    const heading = document.createElement('h3'), row = document.createElement('div');
    heading.textContent = tr(label); heading.id = `taper-${side}`; heading.className = 'penuSectionTitle';
    row.className = 'taperChoices'; row.setAttribute('role', 'group'); row.setAttribute('aria-labelledby', heading.id);
    for (const [level, name] of levels.entries()) {
      const button = document.createElement('button'); button.textContent = tr(name);
      button.dataset.taper = side; button.dataset.level = level;
      button.onclick = () => onTaperChange({ ...taper(), [side]: level });
      row.append(button); taperButtons.push({ button, side, level });
    }
    taperSection.append(heading, row);
  }
  $('penGroups').before(taperSection);
}
for (const [index, group] of [...$('pen').querySelectorAll('optgroup')].entries()) {
  const section = document.createElement('section'), heading = document.createElement('h3'), rows = document.createElement('div');
  section.className = 'penCategory penuSection'; section.setAttribute('role', 'group');
  heading.id = `penCategory${index}`; heading.textContent = group.label; heading.className = 'penuSectionTitle';
  section.setAttribute('aria-labelledby', heading.id); rows.className = 'penRows penuRows';
  for (const option of group.querySelectorAll('option')) {
    const button = document.createElement('button'); button.dataset.pen = option.value; button.textContent = option.textContent;
    button.onclick = () => { $('pen').value = option.value; $('width').value = rememberedWidth(option.value); onChange(); };
    rows.append(button);
  }
  section.append(heading, rows); $('penGroups').append(section);
}
for (const [index, width] of widthValues.entries()) {
  const button = document.createElement('button'), sample = document.createElement('span'), label = document.createElement('span');
  button.dataset.width = width; button.setAttribute('aria-label', tr('reader_thickness_preset',number(index + 1))); button.title = tr('reader_thickness_preset_value',number(index + 1),number(width));
  sample.className = 'widthSample'; sample.style.height = `${Math.max(1, width / 140 * 12)}px`; sample.setAttribute('aria-hidden', 'true');
  label.textContent = number(index + 1); button.append(sample, label);
  button.onclick = () => { $('width').value = width; onChange(); };
  $('widthPresets').append(button);
}
return { sync: syncPenChoice };
}
