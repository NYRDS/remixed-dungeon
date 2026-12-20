// Mod editor app: hash routing, dashboard, per-mod workspace.
// #/            - dashboard: installed mods, create/duplicate
// #/mod/<name>  - workspace: file tree + editors + validate/export/play

import * as api from './api.js';
import { renderTree } from './file-tree.js';
import { pickEditor } from './editors/text-editors.js';
import { mobEditor } from './editors/mob-editor.js';
import { levelEditor } from './editors/level-editor.js';
import { spriteEditor, itemSpritesEditor } from './editors/sprite-editor.js';
import { alchemyEditor } from './editors/alchemy-editor.js';
import { itemEditor } from './editors/item-editor.js';
import { spellEditor } from './editors/spell-editor.js';
import { buffEditor } from './editors/buff-editor.js';
import { objectEditor } from './editors/object-editor.js';
import { effectEditor } from './editors/effect-editor.js';
import { treasuryEditor } from './editors/treasury-editor.js';
import { initHeroesEditor } from './editors/init-heroes-editor.js';
import { plantsEditor } from './editors/plants-editor.js';
import { bestiaryEditor } from './editors/bestiary-editor.js';
import { heroDescEditor } from './editors/hero-desc-editor.js';
import { accessoryEditor } from './editors/accessory-editor.js';
import { campaignEditor } from './editors/campaign-editor.js';
import { templateFor } from './editors/templates.js';
import { uploadFile } from './upload.js';

const sidebar = document.getElementById('sidebar');
const content = document.getElementById('content');
const crumbs = document.getElementById('crumbs');
const actions = document.getElementById('actions');

// narrow layout: the file tree is a drawer (bd mrb) - the toggle lives in
// the topbar, picking a file closes it so the editor gets the full screen
const sidebarToggle = document.getElementById('sidebar-toggle');
if (sidebarToggle) {
  sidebarToggle.addEventListener('click', () => document.body.classList.toggle('sidebar-open'));
}
function closeSidebarDrawer() { document.body.classList.remove('sidebar-open'); }

// workspace-local bridge: in-editor widgets (strings manager language table)
// ask to open another file of the same mod without owning the routing
let currentMod = null;
// openFile runs at module scope but onSaved must refresh the workspace tree -
// the live openWorkspace instance registers itself here
let currentRefreshTree = null;
window.addEventListener('mod-editor:open-file', e => {
  if (currentMod && typeof e.detail === 'string') {
    openFile(currentMod, e.detail);
  }
});

api.onBusy(b => { document.getElementById('busy').hidden = b; });

let currentEditorDirty = null; // () => boolean, set by open editors
let currentEditorDispose = null; // () => void, e.g. the effect editor's anim timer

function resetEditor() {
  if (currentEditorDispose) {
    try { currentEditorDispose(); } catch (e) { /* already gone */ }
  }
  currentEditorDirty = null;
  currentEditorDispose = null;
}

window.addEventListener('beforeunload', e => {
  if (currentEditorDirty && currentEditorDirty()) {
    e.preventDefault();
    e.returnValue = '';
  }
});

function confirmDirty() {
  if (currentEditorDirty && currentEditorDirty()) {
    return window.confirm('Discard unsaved changes?');
  }
  return true;
}

function route() {
  const hash = location.hash || '#/';
  // mod dir names are real on-disk names - downloaded mods can carry
  // spaces, dots and worse, so match loosely and decode
  const modMatch = hash.match(/^#\/mod\/(.+)$/);
  if (modMatch) {
    openWorkspace(decodeURIComponent(modMatch[1]));
  } else {
    openDashboard();
  }
}
window.addEventListener('hashchange', () => { if (confirmDirty()) { route(); } });

// ---------------------------------------------------------------------
// dashboard
// ---------------------------------------------------------------------

async function openDashboard() {
  resetEditor();
  currentMod = null;
  currentRefreshTree = null;
  crumbs.textContent = 'mods';
  actions.innerHTML = '';
  sidebar.innerHTML = '';

  const data = await api.listMods();

  const h = document.createElement('h2');
  h.textContent = 'Installed mods';
  content.innerHTML = '';
  content.appendChild(h);

  const listStatus = document.createElement('div');
  content.appendChild(listStatus);

  async function refresh() {
    await openDashboard();
  }

  function switchMod(name) {
    return async () => {
      if (!window.confirm('Switch the game to ' + name + ' and restart it?')) { return; }
      try {
        const result = await api.selectMod(name);
        if (!result.restarting && !result.alreadyActive) { return; }
        if (result.alreadyActive) {
          listStatus.className = 'status-ok';
          listStatus.textContent = name + ' is already active';
          return;
        }
        content.innerHTML = '<p>Game restarting into <b>' + name + '</b>… ' +
          '<span class="hint">(the page will reconnect when the server is back)</span></p>';
        waitServerBack(90);
      } catch (e) {
        listStatus.className = 'status-err';
        listStatus.textContent = e.message;
      }
    };
  }

  const ul = document.createElement('ul');
  ul.className = 'mod-list';
  for (const mod of data.mods) {
    const li = document.createElement('li');
    const info = document.createElement('div');
    info.className = 'grow';
    const title = document.createElement('div');
    title.className = 'title';
    title.textContent = mod.name + (mod.active ? '  ● active' : '');
    const meta = document.createElement('div');
    meta.className = 'meta';
    meta.textContent = `dir: ${mod.installDir} · v${mod.hrVersion} · by ${mod.author}` +
      (mod.builtin ? ' · built-in' : '');
    info.appendChild(title);
    info.appendChild(meta);
    li.appendChild(info);

    if (!mod.builtin) {
      const edit = document.createElement('button');
      edit.className = 'primary';
      edit.textContent = 'Edit';
      edit.addEventListener('click', () => { location.hash = '#/mod/' + encodeURIComponent(mod.installDir); });
      li.appendChild(edit);
    } else {
      // start editing from the full game content instead of the minimal
      // template - the whole builtin tree copied into a new writable mod
      const clone = document.createElement('button');
      clone.textContent = 'Clone as editable mod';
      clone.addEventListener('click', async () => {
        const to = window.prompt('Copy the built-in game content to mod name:', 'MyRemix');
        if (!to) { return; }
        try {
          const result = await api.cloneBuiltin(to.trim(), to.trim(), 'Unknown');
          listStatus.className = 'status-ok';
          listStatus.textContent = 'cloned ' + result.files + ' files ('
            + Math.round(result.bytes / 1024) + ' KB)';
          setTimeout(refresh, 300);
        } catch (e) {
          listStatus.className = 'status-err';
          listStatus.textContent = e.message;
        }
      });
      li.appendChild(clone);
    }

    // every row (builtin included) can be made active - the only way back
    // to Remixed from the editor is here
    const play = document.createElement('button');
    play.textContent = mod.active ? 'Restart' : 'Play';
    play.addEventListener('click', switchMod(mod.installDir));
    li.appendChild(play);

    if (!mod.builtin) {
      const dup = document.createElement('button');
      dup.textContent = 'Duplicate';
      dup.addEventListener('click', async () => {
        const to = window.prompt('Copy ' + mod.installDir + ' to mod name:', mod.installDir + '_copy');
        if (!to) { return; }
        try {
          await api.duplicateMod(mod.installDir, to.trim());
          await refresh();
        } catch (e) {
          listStatus.className = 'status-err';
          listStatus.textContent = e.message;
        }
      });
      li.appendChild(dup);

      const del = document.createElement('button');
      del.className = 'danger';
      del.textContent = 'Delete';
      del.addEventListener('click', async () => {
        if (!window.confirm('Delete mod ' + mod.installDir + '? Its saves go with it.')) { return; }
        try {
          await api.deleteMod(mod.installDir);
          if (mod.active) {
            waitServerBack(90); // active-mod delete restarts the game
            return;
          }
          // deletion runs on the game thread after the response - give it a
          // beat before re-fetching the list
          setTimeout(refresh, 800);
        } catch (e) {
          listStatus.className = 'status-err';
          listStatus.textContent = e.message;
        }
      });
      li.appendChild(del);
    }
    ul.appendChild(li);
  }
  content.appendChild(ul);

  const panel = document.createElement('div');
  panel.className = 'panel';
  panel.innerHTML = '<h3>New mod</h3>';

  const grid = document.createElement('div');
  grid.className = 'field-grid';
  const fields = [
    ['Mod id (dir name)', 'name', 'MyMod'],
    ['Title', 'title', 'My Mod'],
    ['Author', 'author', ''],
    ['Description', 'description', ''],
  ];
  const inputs = {};
  for (const [labelText, key, placeholder] of fields) {
    const label = document.createElement('label');
    label.textContent = labelText;
    const input = document.createElement('input');
    input.placeholder = placeholder;
    inputs[key] = input;
    grid.appendChild(label);
    grid.appendChild(input);
  }
  panel.appendChild(grid);

  const create = document.createElement('button');
  create.className = 'primary';
  create.textContent = 'Create from template';
  create.addEventListener('click', async () => {
    try {
      await api.createMod({
        name: inputs.name.value.trim(),
        title: inputs.title.value.trim() || inputs.name.value.trim(),
        author: inputs.author.value.trim() || 'Unknown',
        description: inputs.description.value.trim()
      });
      location.hash = '#/mod/' + encodeURIComponent(inputs.name.value.trim());
    } catch (e) {
      listStatus.className = 'status-err';
      listStatus.textContent = e.message;
    }
  });
  panel.appendChild(create);
  content.appendChild(panel);
}

// ---------------------------------------------------------------------
// workspace
// ---------------------------------------------------------------------

async function openWorkspace(modName) {
  resetEditor();
  currentMod = modName;
  crumbs.textContent = modName;
  content.innerHTML = '<p class="hint">loading…</p>';

  // sidebar: file tree (renderTree clears its container, so re-rendering refreshes)
  sidebar.innerHTML = '';
  const treeBox = document.createElement('div');
  sidebar.appendChild(treeBox);

  function refreshTree() {
    renderTree(treeBox, {
      mod: modName,
      onOpen: file => openFile(modName, file),
      onNewFile: async dir => {
        const name = window.prompt('New file name (relative to ' + (dir || 'mod root') + '):');
        if (!name) { return; }
        // a path-shaped name ("spritesDesc/X.json") is mod-root-relative on
        // purpose - the mob form's placeholder suggests exactly that shape,
        // and prepending the open dir silently double-nests it (bd dv5)
        let path = name.trim().replace(/^\.?\/+/, '');
        if (!path.includes('/')) {
          path = dir ? dir + '/' + path : path;
        }
        const template = templateFor(path);
        try {
          await api.saveModFile(modName, path, template ? template.content : '');
          refreshTree();
          openFile(modName, path);
        } catch (e) { alert(e.message); }
      },
      onUpload: async dir => {
        // binary assets (png/jpg art, sound files, fonts) - picked locally,
        // stored verbatim; the picker's own file name becomes the mod file name
        const path = await uploadFile(modName, null, '*/*',
          ['.png', '.jpg', '.jpeg', '.ogg', '.mp3', '.wav', '.ttf', '.otf']);
        if (path) {
          // upload without a suggested name saved under the picker's name at
          // mod root - move it into the target dir when one is open
          if (dir) {
            const base = path.split('/').pop();
            try {
              await api.renameModFile(modName, path, dir + '/' + base);
            } catch (e) { alert(e.message); }
          }
          refreshTree();
        }
      },
      onDelete: async path => {
        if (!window.confirm('Delete ' + path + '?')) { return; }
        try {
          await api.deleteModFile(modName, path);
          refreshTree();
        } catch (e) { alert(e.message); }
      },
      onRename: async path => {
        const name = path.split('/').pop();
        const to = window.prompt('Rename ' + name + ' to:', name);
        if (!to || to === name) { return; }
        const newPath = path.slice(0, path.length - name.length) + to;
        try {
          await api.renameModFile(modName, path, newPath);
          refreshTree();
          openFile(modName, newPath);
        } catch (e) { alert(e.message); }
      },
      onCopy: async path => {
        const name = path.split('/').pop();
        const dot = name.lastIndexOf('.');
        const suggested = dot > 0
          ? name.slice(0, dot) + '_copy' + name.slice(dot)
          : name + '_copy';
        const dir = path.includes('/') ? path.slice(0, path.lastIndexOf('/') + 1) : '';
        const to = window.prompt('Copy ' + name + ' to:', dir + suggested);
        if (!to || to === path) { return; }
        try {
          if (/\.(png|jpg|jpeg|ttf|otf|ogg|mp3|wav)$/i.test(to)) {
            // binary copy: fetch raw bytes, store verbatim via save_binary
            const res = await fetch(api.rawUrl(modName, path));
            if (!res.ok) { throw new Error('read failed: ' + res.status); }
            const buffer = await res.arrayBuffer();
            let binary = '';
            const bytes = new Uint8Array(buffer);
            for (let i = 0; i < bytes.length; i += 0x8000) {
              binary += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
            }
            await api.saveBinary(modName, to, btoa(binary));
          } else {
            const data = await api.readModFile(modName, path);
            await api.saveModFile(modName, to, data.content);
          }
          refreshTree();
        } catch (e) { alert(e.message); }
      }
    });
  }
  refreshTree();

  // actions: validate / export / play (select+restart)
  actions.innerHTML = '';

  const validate = document.createElement('button');
  validate.textContent = 'Validate';
  validate.addEventListener('click', () => runValidate(modName));
  actions.appendChild(validate);

  const exportBtn = document.createElement('button');
  exportBtn.textContent = 'Export .zip';
  exportBtn.addEventListener('click', () => {
    // hidden <a download> - window.open is silently eaten by popup blockers
    // and embedded browsers (observed live in IAB)
    const a = document.createElement('a');
    a.href = api.exportUrl(modName);
    a.download = modName + '.zip';
    document.body.appendChild(a);
    a.click();
    a.remove();
  });
  actions.appendChild(exportBtn);

  const play = document.createElement('button');
  play.className = 'primary';
  play.textContent = 'Play this mod';
  play.addEventListener('click', async () => {
    if (!confirmDirty()) { return; }
    if (!window.confirm('Switch the game to ' + modName + ' and restart it?')) { return; }
    try {
      const result = await api.selectMod(modName);
      content.innerHTML = '<p>Game restarting into <b>' + modName + '</b>… ' +
        '<span class="hint">(the page will reconnect when the server is back)</span></p>';
      if (!result.restarting && !result.alreadyActive) { return; }
      waitServerBack(90);
    } catch (e) { alert(e.message); }
  });
  actions.appendChild(play);

  // landing pane
  content.innerHTML = '';
  const h = document.createElement('h2');
  h.textContent = modName;
  content.appendChild(h);
  // phone-first: the old 9-line paragraph pushed the actual workflow below
  // the fold - a 4-step checklist leads, the full editor map collapses (bd 33n)
  const steps = document.createElement('ol');
  for (const s of [
    'Create files with "+ file" in a folder on the left - templates fill them in.',
    'Edit: mobs/stats get forms, maps get a painter, Dungeon.json gets the campaign graph.',
    'Validate checks everything; click a message to jump to the file.',
    '"Play this mod" activates it and restarts the game.',
  ]) {
    const li = document.createElement('li');
    li.textContent = s;
    steps.appendChild(li);
  }
  content.appendChild(steps);
  const details = document.createElement('details');
  const summary = document.createElement('summary');
  summary.className = 'hint';
  summary.textContent = 'which editor opens which file?';
  details.appendChild(summary);
  const hint = document.createElement('p');
  hint.className = 'hint';
  hint.textContent = 'Form editors: mobsDesc, spritesDesc (and hero/spritesDesc), levelObjects, ' +
    'effects, plantsDesc, scripts/items, scripts/spells, scripts/buffs, scripts/alchemy_recipes.json; ' +
    'levelsDesc maps open the level painter, Dungeon.json the campaign graph editor, ' +
    '*Treasury.json the loot editor, Bestiary.json the spawn ' +
    'table; hero/initHeroes opens the class loadout editor; strings files open the pairs editor with ' +
    'a per-language manager; lua files get snippet + API-reference help; everything else is a ' +
    'validated text editor.';
  details.appendChild(hint);
  content.appendChild(details);

  await runValidate(modName, true);
}

// bd 6tw: the restarted server comes back whenever the successor process
// wins the port (retry-bind window) - poll for it instead of one delayed
// reload that lands on a dead port
function waitServerBack(timeoutS) {
  const deadline = Date.now() + timeoutS * 1000;
  (function probe() {
    if (Date.now() > deadline) {
      content.innerHTML = '<p class="status-err">Server did not come back within '
        + timeoutS + 's - reload the page manually.</p>';
      return;
    }
    fetch('/api/mods/list', { cache: 'no-store' })
      .then(r => { if (r.ok) { window.location.reload(); } else { throw 0; } })
      .catch(() => setTimeout(probe, 1000));
  })();
}

async function runValidate(modName, quiet) {
  let box = document.getElementById('validate-box');
  if (!box) {
    box = document.createElement('div');
    box.id = 'validate-box';
    box.className = 'panel';
    content.prepend(box);
  }
  box.innerHTML = '<h3>Validation</h3><p class="hint">running…</p>';
  // messages start with the offending file ("levelsDesc/X.json: ..."); entries
  // naming a file become clickable and open it in an editor. Path segments
  // must not match spaces - otherwise the whole sentence is swallowed.
  const fileRef = msg => {
    const m = msg.match(/(?:[\w.-]+\/)*[\w.-]+\.(?:json|lua|png|jpg|ogg|mp3|wav)/i);
    return m ? m[0] : null;
  };
  const entryLi = (msg, isErr) => {
    const li = document.createElement('li');
    const file = fileRef(msg);
    if (file) {
      li.textContent = msg;
      li.title = 'click to open ' + file;
      li.classList.add('clickable-entry');
      li.addEventListener('click', () => openFile(modName, file));
    } else {
      li.textContent = msg;
    }
    if (!isErr && file) { li.classList.add('warn-entry'); } // styling hook
    return li;
  };
  try {
    const result = await api.validateMod(modName);
    box.innerHTML = '<h3>Validation</h3>';
    const stats = document.createElement('p');
    stats.className = 'hint';
    stats.textContent = `${result.stats.jsonFiles} json · ${result.stats.luaFiles} lua files checked`;
    box.appendChild(stats);
    if (result.errors.length) {
      const ul = document.createElement('ul');
      ul.className = 'error-list';
      for (const e of result.errors.slice(0, 30)) {
        ul.appendChild(entryLi(e, true));
      }
      box.appendChild(ul);
    }
    if (result.warnings && result.warnings.length) {
      const wtitle = document.createElement('p');
      wtitle.className = 'hint';
      wtitle.textContent = 'warnings:';
      box.appendChild(wtitle);
      const ul = document.createElement('ul');
      ul.className = 'error-list';
      for (const w of result.warnings.slice(0, 30)) {
        ul.appendChild(entryLi(w, false));
      }
      box.appendChild(ul);
    }
    if (!result.errors.length && (!result.warnings || !result.warnings.length) && !quiet) {
      const ok = document.createElement('p');
      ok.className = 'status-ok';
      ok.textContent = 'no problems found';
      box.appendChild(ok);
    }
  } catch (e) {
    box.innerHTML = '<h3>Validation</h3><p class="status-err">' + e.message + '</p>';
  }
}

// ---------------------------------------------------------------------
// file editors
// ---------------------------------------------------------------------

// adopt a structured editor's dirty/dispose hooks; null ed = the editor
// rendered its own fallback (text editor) and manages itself
function adoptEditor(ed) {
  currentEditorDirty = ed && ed.isDirty ? ed.isDirty : null;
  currentEditorDispose = ed && ed.dispose ? ed.dispose : null;
}

// a structured editor that bounced to its internal text editor has no
// dirty hooks of its own - fall back to the generic input listener so
// unsaved text edits still get the discard confirm
function adoptTextFallback(content) {
  let dirty = false;
  content.addEventListener('input', () => { dirty = true; }, { once: true });
  currentEditorDirty = () => dirty;
  currentEditorDispose = null;
}

async function openFile(modName, file) {
  if (!confirmDirty()) { return; }
  resetEditor();
  closeSidebarDrawer(); // phone: the drawer must not cover the editor
  const lower = file.toLowerCase();

  // structured editors load their own data, fall back to text editors
  // internally for shapes they do not model, and report dirtiness themselves
  try {
    if (lower.startsWith('mobsdesc/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await mobEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower.startsWith('spritesdesc/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      // spritesDesc/items.json is a per-item map (imageFile/imageIndex), not a
      // sheet descriptor - its own form, never the animation editor (bd a3u);
      // sheet-shaped content falls back to the json text editor
      if (lower === 'spritesdesc/items.json') {
        const ed = await itemSpritesEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() });
        if (ed) { adoptEditor(ed); } else { adoptTextFallback(content); }
      } else {
        adoptEditor(await spriteEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      }
      return;
    }
    // hero sprite descriptors are the same sheet shape (RetroHeroSpriteDef)
    if (lower.startsWith('hero/spritesdesc/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await spriteEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower === 'scripts/alchemy_recipes.json') {
      content.innerHTML = '';
      adoptEditor(await alchemyEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower.startsWith('scripts/items/') && lower.endsWith('.lua')) {
      content.innerHTML = '';
      adoptEditor(await itemEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower.startsWith('scripts/spells/') && lower.endsWith('.lua')) {
      content.innerHTML = '';
      adoptEditor(await spellEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower.startsWith('scripts/buffs/') && lower.endsWith('.lua')) {
      content.innerHTML = '';
      adoptEditor(await buffEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower.startsWith('levelobjects/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await objectEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower.startsWith('effects/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await effectEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower.startsWith('plantsdesc/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await plantsEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    // hero class/subclass registry entries (HeroClass/HeroSubClass data kinds)
    if (lower.startsWith('heroesdesc/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await heroDescEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    // cosmetic accessories (Accessory data kinds)
    if (lower.startsWith('accessoriesdesc/') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await accessoryEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    // hero loadouts (hero/initHeroes.json, hero/initHeroesDebug.json)
    if (lower.startsWith('hero/initheroes') && lower.endsWith('.json')) {
      content.innerHTML = '';
      adoptEditor(await initHeroesEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    // loot tables and spawn tables are structured files that only wear a
    // levelsDesc/ address - match them before the level painter
    if (lower.startsWith('levelsdesc/') && /treasury\.json$/.test(lower)) {
      content.innerHTML = '';
      adoptEditor(await treasuryEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    if (lower === 'levelsdesc/bestiary.json') {
      content.innerHTML = '';
      adoptEditor(await bestiaryEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
    // the campaign graph (Dungeon.json and its variants) is a node editor,
    // not a map painter; exotic shapes fall back to the json editor inside
    if (/^levelsdesc\/dungeon[\w.-]*\.json$/.test(lower)) {
      content.innerHTML = '';
      const ed = await campaignEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() });
      if (ed) {
        adoptEditor(ed);
      } else {
        // the editor fell back to its internal text editor - give it the
        // same dirty tracking the plain text path has
        adoptTextFallback(content);
      }
      return;
    }
    if (lower.startsWith('levelsdesc/') && lower.endsWith('.json') && !file.endsWith('Dungeon.json')) {
      content.innerHTML = '';
      adoptEditor(await levelEditor(content, { mod: modName, file, api, onSaved: () => currentRefreshTree && currentRefreshTree() }));
      return;
    }
  } catch (e) {
    // a half-rendered editor must not die silently (e.g. readonly IDL property crash)
    content.textContent = 'Editor failed: ' + e.message;
    return;
  }

  const data = await api.readModFile(modName, file);
  content.innerHTML = '';
  const editor = pickEditor(file);
  let dirty = false;
  editor(content, {
    mod: modName,
    file,
    content: data.content,
    source: data.source,
    onSaved: () => { dirty = false; }
  });
  content.addEventListener('input', () => { dirty = true; }, { once: true });
  currentEditorDirty = () => dirty;
}

route();
