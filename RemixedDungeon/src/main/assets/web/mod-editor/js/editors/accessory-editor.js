// Structured editor for accessoriesDesc/<Kind>.json (Accessory.java):
// the frame in items/accessories.png (28px row-major frames) plus the
// cover flags, IAP gate and badge/class restrictions. The worn overlay
// png is hero_modern/accessories/<Kind>.png (image editor / upload).
// Unknown keys survive a save.

import * as api from '../api.js';
import { iconPicker } from './lua-desc-table.js';

export async function accessoryEditor(content, ctx) {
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
  const barEl = document.createElement('div');
  barEl.className = 'editor-bar';
  const title = document.createElement('strong');
  title.textContent = 'Accessory: ' + kind;
  const save = document.createElement('button');
  save.className = 'primary';
  save.textContent = 'Save';
  barEl.appendChild(title);
  barEl.appendChild(save);
  content.appendChild(barEl);

  const status = document.createElement('div');
  content.appendChild(status);

  const panelEl = document.createElement('div');
  panelEl.className = 'panel';
  const h = document.createElement('h3');
  h.textContent = 'Accessory descriptor';
  panelEl.appendChild(h);
  const grid = document.createElement('div');
  grid.className = 'field-grid';
  panelEl.appendChild(grid);
  content.appendChild(panelEl);

  let dirty = false;
  const markDirty = () => { dirty = true; };

  const label = document.createElement('label');
  label.textContent = 'image (frame in items/accessories.png)';
  const input = document.createElement('input');
  input.type = 'number';
  input.value = Number.isFinite(obj.image) ? obj.image : 0;
  input.addEventListener('input', markDirty);
  grid.appendChild(label);
  grid.appendChild(input);

  const checks = {};
  for (const [key, labelText] of [
    ['coverHair', 'coverHair (hat hides hair)'],
    ['coverFacialHair', 'coverFacialHair'],
    ['coverItems', 'coverItems (masks hide amulet/rings)'],
    ['nonIap', 'nonIap (not an IAP purchase - free/everyone)'],
  ]) {
    const cl = document.createElement('label');
    cl.textContent = labelText;
    const cb = document.createElement('input');
    cb.type = 'checkbox';
    cb.checked = !!obj[key];
    cb.addEventListener('change', markDirty);
    grid.appendChild(cl);
    grid.appendChild(cb);
    checks[key] = cb;
  }

  const bl = document.createElement('label');
  bl.textContent = 'badge (granted when equipped)';
  const badge = document.createElement('input');
  badge.value = obj.badge == null ? '' : String(obj.badge);
  badge.placeholder = 'BADGE enum name, empty = none';
  badge.addEventListener('input', markDirty);
  grid.appendChild(bl);
  grid.appendChild(badge);

  const fl = document.createElement('label');
  fl.textContent = 'forbiddenClass (hero class kind)';
  const forbidden = document.createElement('input');
  forbidden.value = obj.forbiddenClass == null ? '' : String(obj.forbiddenClass);
  forbidden.placeholder = 'e.g. MAGE, empty = all classes';
  forbidden.addEventListener('input', markDirty);
  grid.appendChild(fl);
  grid.appendChild(forbidden);

  const hint = document.createElement('p');
  hint.className = 'hint';
  hint.textContent = 'Worn overlay art lives at hero_modern/accessories/' + kind +
    '.png (upload it via the image editor). Display name comes from strings key ' +
    kind + '_Name.';
  panelEl.appendChild(hint);

  // the sheet is fixed - a stand-in "input" satisfies the shared picker
  const fakeFileInput = {
    value: 'items/accessories.png',
    addEventListener: () => {}
  };
  iconPicker(content, ctx, { image: input, imageFile: fakeFileInput }, {
    frame: 28,
    imageKey: 'image',
    imageFileKey: 'imageFile',
    title: 'Frame in items/accessories.png (click to pick)',
    onPicked: markDirty
  });

  save.addEventListener('click', async () => {
    const v = input.value.trim();
    if (v !== '') {
      const n = Number(v);
      if (!Number.isFinite(n)) {
        status.className = 'status-err';
        status.textContent = 'image is not a number';
        return;
      }
      obj.image = n;
    } else {
      delete obj.image;
    }
    for (const key of Object.keys(checks)) {
      if (checks[key].checked) { obj[key] = true; } else { delete obj[key]; }
    }
    const bv = badge.value.trim();
    if (bv !== '') { obj.badge = bv; } else { delete obj.badge; }
    const fv = forbidden.value.trim();
    if (fv !== '') { obj.forbiddenClass = fv; } else { delete obj.forbiddenClass; }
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
