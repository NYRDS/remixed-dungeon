// Structured editor for heroesDesc/<Kind>.json - the data-backed hero class
// registry (HeroClass.fromDesc / HeroSubClass.fromDesc). An entry naming
// "subClassOf" is a subclass def; everything else is a playable class.
// Mods add classes/subclasses by shipping this json (+ an initHeroes.json
// loadout section for classes, + optional scripts/heroes/<Kind>.lua powers).
// Unknown keys survive a save.

import * as api from '../api.js';
import { DEFENSE_KINDS } from './mob-editor.js';

const HERO_ACTIONS = [
  'Scroll_ACRead', 'TomeOfMastery_ACRead', 'Stylus_ACInscribe',
  'Food_ACExtendAnother', 'Ankh_ACEquip', 'Moongrace_ACPray',
];

function panel(content, title) {
  const panelEl = document.createElement('div');
  panelEl.className = 'panel';
  const h = document.createElement('h3');
  h.textContent = title;
  panelEl.appendChild(h);
  const grid = document.createElement('div');
  grid.className = 'field-grid';
  panelEl.appendChild(grid);
  content.appendChild(panelEl);
  return grid;
}

function field(grid, labelText, value, opts = {}) {
  const label = document.createElement('label');
  label.textContent = labelText;
  const input = document.createElement('input');
  input.value = value == null ? '' : String(value);
  if (opts.list) { input.setAttribute('list', opts.list); }
  if (opts.placeholder) { input.placeholder = opts.placeholder; }
  grid.appendChild(label);
  grid.appendChild(input);
  if (opts.list && opts.suggestions) {
    const dataList = document.createElement('datalist');
    dataList.id = opts.list;
    for (const s of opts.suggestions) {
      const o = document.createElement('option');
      o.value = s;
      dataList.appendChild(o);
    }
    grid.parentElement.appendChild(dataList);
  }
  return input;
}

function listField(grid, labelText, key, value, suggestions, inputs, listKeys) {
  const input = field(grid, labelText + ' (comma-separated)',
    Array.isArray(value) ? value.join(', ') : '',
    { list: key + 'List', suggestions, placeholder: 'a, b, c' });
  inputs[key] = input;
  listKeys.add(key);
}

function checkField(grid, labelText, checked, onChange) {
  const label = document.createElement('label');
  label.textContent = labelText;
  const input = document.createElement('input');
  input.type = 'checkbox';
  input.checked = !!checked;
  input.addEventListener('change', onChange);
  grid.appendChild(label);
  grid.appendChild(input);
  return input;
}

function hint(content, html) {
  const p = document.createElement('p');
  p.className = 'hint';
  p.innerHTML = html;
  content.appendChild(p);
}

export async function heroDescEditor(content, ctx) {
  const data = await api.readModFile(ctx.mod, ctx.file);
  let obj;
  try {
    obj = JSON.parse(data.content);
  } catch (e) {
    const { jsonEditor } = await import('./text-editors.js');
    await jsonEditor(content, Object.assign({}, ctx, { content: data.content }));
    return null;
  }
  if (obj == null || typeof obj !== 'object' || Array.isArray(obj)) {
    const { jsonEditor } = await import('./text-editors.js');
    await jsonEditor(content, Object.assign({}, ctx, { content: data.content }));
    return null;
  }

  const kind = ctx.file.split('/').pop().replace(/\.json$/, '');
  const isSub = typeof obj.subClassOf === 'string' && obj.subClassOf.length > 0;

  const barEl = document.createElement('div');
  barEl.className = 'editor-bar';
  const title = document.createElement('strong');
  title.textContent = (isSub ? 'Hero subclass: ' : 'Hero class: ') + kind;
  const save = document.createElement('button');
  save.className = 'primary';
  save.textContent = 'Save';
  barEl.appendChild(title);
  barEl.appendChild(save);
  content.appendChild(barEl);

  const status = document.createElement('div');
  content.appendChild(status);

  const inputs = {};
  const listKeys = new Set();
  let dirty = false;
  const markDirty = () => { dirty = true; };

  if (isSub) {
    // HeroSubClass.fromDesc: title + desc required, parent class required
    const grid = panel(content, 'Subclass descriptor (of ' + obj.subClassOf + ')');
    inputs.title = field(grid, 'title (strings key)', obj.title, { placeholder: 'HeroSubClass_Name' });
    inputs.desc = field(grid, 'desc (strings key)', obj.desc, { placeholder: 'HeroSubClass_Desc' });
    inputs.armorKind = field(grid, 'armorKind', obj.armorKind == null ? 'ClassArmor' : obj.armorKind, { placeholder: 'ClassArmor' });
    inputs.subClassOf = field(grid, 'subClassOf (parent class kind)', obj.subClassOf);
    listField(grid, 'immunities', 'immunities', obj.immunities, DEFENSE_KINDS, inputs, listKeys);
    listField(grid, 'resistances', 'resistances', obj.resistances, DEFENSE_KINDS, inputs, listKeys);
    for (const k of ['title', 'desc', 'armorKind', 'subClassOf']) {
      inputs[k].addEventListener('input', markDirty);
    }
    hint(content,
      'A heroesDesc entry naming <code>subClassOf</code> is a subclass of that class. ' +
      'Name/desc come from the strings keys above; immunities/resistances take buff kind names.');
  } else {
    // HeroClass.fromDesc: everything optional, defaults filled engine-side
    const grid = panel(content, 'Class descriptor');
    inputs.title = field(grid, 'title (strings key)', obj.title, { placeholder: 'HeroClass_' + kind });
    inputs.perks = field(grid, 'perks (string-array key)', obj.perks, { placeholder: 'HeroClass_' + kind + 'Perks' });
    inputs.armorKind = field(grid, 'armorKind', obj.armorKind == null ? 'ClassArmor' : obj.armorKind, { placeholder: 'ClassArmor' });
    inputs.masteryBadge = field(grid, 'masteryBadge (Badges enum name)', obj.masteryBadge, { placeholder: 'MASTERY_MAGE' });
    inputs.tag = field(grid, 'tag (sprite/tag name)', obj.tag, { placeholder: kind.toLowerCase() });

    const genderLabel = document.createElement('label');
    genderLabel.textContent = 'gender';
    const genderSel = document.createElement('select');
    for (const g of ['MASCULINE', 'FEMININE']) {
      const o = document.createElement('option');
      o.value = g;
      o.textContent = g;
      genderSel.appendChild(o);
    }
    genderSel.value = obj.gender === 'FEMININE' ? 'FEMININE' : 'MASCULINE';
    genderSel.addEventListener('change', markDirty);
    grid.appendChild(genderLabel);
    grid.appendChild(genderSel);
    inputs.gender = genderSel;

    const tome = checkField(grid, 'tomeGivesMastery (generic TomeOfMastery serves this class)',
      obj.tomeGivesMastery === undefined ? true : obj.tomeGivesMastery, markDirty);
    inputs.tomeGivesMastery = tome;

    listField(grid, 'forbiddenActions', 'forbiddenActions', obj.forbiddenActions, HERO_ACTIONS, inputs, listKeys);
    listField(grid, 'friendlyMobs', 'friendlyMobs', obj.friendlyMobs, null, inputs, listKeys);
    listField(grid, 'immunities', 'immunities', obj.immunities, DEFENSE_KINDS, inputs, listKeys);
    listField(grid, 'resistances', 'resistances', obj.resistances, DEFENSE_KINDS, inputs, listKeys);

    hint(content,
      'A playable class also needs: a <code>hero/initHeroes.json</code> section named ' +
      '<code>' + kind + '</code> (the loadout - edit it here in the editor), a head sprite ' +
      '<code>hero/head/' + kind + '_NONE.png</code>, strings for the title key, and the perks ' +
      'array as a multi-value strings line <code>["' + (obj.perks || 'HeroClass_' + kind + 'Perks') + '","perk one","perk two"]</code>. ' +
      'Optional powers: <code>scripts/heroes/' + kind + '.lua</code> (new-file template there).');
  }

  const { renderLuaHelp } = await import('./text-editors.js');
  renderLuaHelp(content, ctx, { snippets: false });

  save.addEventListener('click', async () => {
    // scalar keys: empty string deletes (engine fills defaults)
    for (const k of (isSub ? ['title', 'desc', 'armorKind', 'subClassOf']
                           : ['title', 'perks', 'armorKind', 'masteryBadge', 'tag'])) {
      const v = inputs[k].value.trim();
      if (v !== '') { obj[k] = v; } else { delete obj[k]; }
    }
    if (!isSub) {
      if (inputs.gender.value === 'FEMININE') { obj.gender = 'FEMININE'; } else { delete obj.gender; }
      if (inputs.tomeGivesMastery.checked) { delete obj.tomeGivesMastery; } else { obj.tomeGivesMastery = false; }
    }
    // comma lists -> string arrays; empty list deletes
    for (const k of listKeys) {
      const items = inputs[k].value.split(',').map(s => s.trim()).filter(Boolean);
      if (items.length) { obj[k] = items; } else { delete obj[k]; }
    }
    try {
      await api.saveModFile(ctx.mod, ctx.file, JSON.stringify(obj, null, 3) + '\n');
      status.className = 'status-ok';
      status.textContent = 'saved';
      dirty = false;
      ctx.onSaved && ctx.onSaved();
    } catch (e) {
      status.className = 'status-err';
      status.textContent = e.message;
    }
  });

  return { isDirty: () => dirty };
}
