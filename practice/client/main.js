import * as monaco from 'monaco-editor/esm/vs/editor/editor.api';
import 'monaco-editor/esm/vs/basic-languages/java/java.contribution';
import EditorWorker from 'monaco-editor/esm/vs/editor/editor.worker?worker';
import { marked } from 'marked';

self.MonacoEnvironment = { getWorker: () => new EditorWorker() };

const $ = (s) => document.querySelector(s);
const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
async function api(url, opts = {}) {
  const res = await fetch(url, { headers: { 'Content-Type': 'application/json' }, ...opts, body: opts.body ? JSON.stringify(opts.body) : undefined });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || `HTTP ${res.status}`);
  return data;
}

const editor = monaco.editor.create($('#editor'), {
  language: 'java', theme: 'vs-dark', automaticLayout: true, minimap: { enabled: false }, fontSize: 14, tabSize: 4, value: ''
});

let current = null;
const gradedModel = editor.getModel();
let mode = 'design';
let busy = false;
let saveTimer = null;
let config = null;

// ---------- resizable panels ----------
// Each .splitter resizes data-target along data-prop; data-grow="before" means the
// target sits after the handle (dragging toward the start enlarges it).
function initSplitters() {
  const MIN = 120;
  document.querySelectorAll('.splitter').forEach((sp) => {
    const target = $(sp.dataset.target);
    const horiz = sp.dataset.prop === 'width';
    const key = `layout:${sp.dataset.target}`;
    const before = sp.dataset.grow !== 'before';
    const parent = target.parentElement;
    const clamp = (v) => {
      const total = horiz ? parent.clientWidth : parent.clientHeight;
      return Math.max(MIN, Math.min(v, total - MIN));
    };
    const apply = (v) => { target.style[sp.dataset.prop] = `${clamp(v)}px`; target.style.flex = 'none'; };
    const saved = parseFloat(localStorage.getItem(key));
    if (saved) apply(saved);
    sp.onpointerdown = (e) => {
      e.preventDefault();
      sp.setPointerCapture(e.pointerId);
      const start = horiz ? e.clientX : e.clientY;
      const startSize = horiz ? target.offsetWidth : target.offsetHeight;
      sp.classList.add('dragging');
      document.body.classList.add('resizing');
      sp.onpointermove = (ev) => {
        const delta = (horiz ? ev.clientX : ev.clientY) - start;
        apply(startSize + (before ? delta : -delta));
        editor.layout();
      };
      sp.onpointerup = sp.onpointercancel = () => {
        sp.onpointermove = sp.onpointerup = sp.onpointercancel = null;
        sp.classList.remove('dragging');
        document.body.classList.remove('resizing');
        localStorage.setItem(key, parseFloat(target.style[sp.dataset.prop]));
        editor.layout();
      };
    };
    sp.ondblclick = () => {
      localStorage.removeItem(key);
      target.style[sp.dataset.prop] = ''; target.style.flex = '';
      editor.layout();
    };
  });
  window.addEventListener('resize', () => {
    document.querySelectorAll('.splitter').forEach((sp) => {
      const t = $(sp.dataset.target);
      if (t.style.flex === 'none') {
        const horiz = sp.dataset.prop === 'width';
        const total = horiz ? t.parentElement.clientWidth : t.parentElement.clientHeight;
        const cur = parseFloat(t.style[sp.dataset.prop]);
        if (cur > total - 120) t.style[sp.dataset.prop] = `${Math.max(120, total - 120)}px`;
      }
    });
  });
}
initSplitters();

// ---------- config + problem list ----------
async function loadConfig() {
  config = await api('/api/config');
  const jdk = config.jdk.ok ? `JDK ${config.jdk.version}` : 'JDK missing';
  const ai = config.llm.enabled ? `AI: ${config.llm.model}` : 'AI review off';
  $('#status').textContent = `${jdk} · ${ai}`;
  if (!config.jdk.ok) {
    $('#results').innerHTML = `<div class="banner badb">${esc(config.jdk.message)}</div>`;
  }
}

async function loadList() {
  const list = await api('/api/problems');
  $('#problem-list').innerHTML = list.map((p) => {
    const b = p.progress.solved
      ? `<span class="badge ${p.progress.solvedWithHelp ? 'help' : 'solved'}">${p.progress.solvedWithHelp ? 'solved*' : 'solved'}</span>`
      : (p.progress.attempts ? `<span class="badge">${p.progress.bestPassed}/${p.progress.total || '?'}</span>` : '');
    return `<div class="prob ${current?.id === p.id ? 'active' : ''}" data-id="${esc(p.id)}">${b}<div>${esc(p.title)}</div><small>${esc(p.difficulty)}${p.patterns.length ? ' · ' + esc(p.patterns.join(', ')) : ''}</small></div>`;
  }).join('') + '<small style="color:var(--mut)">solved* = used reveal</small>';
  document.querySelectorAll('.prob').forEach((el) => el.onclick = () => openProblem(el.dataset.id));
  return list;
}

async function openProblem(id) {
  const p = await api(`/api/problems/${id}`);
  current = p;
  location.hash = id;
  $('#problem-title').textContent = p.title;
  gradedModel.setValue(p.draft ?? p.starter);
  $('#pane-req').innerHTML = `<h3>${esc(p.title)}</h3><ul>${p.requirements.map((r) => `<li>${marked.parseInline(r)}</li>`).join('')}</ul>`;
  $('#diagram').src = p.hasDiagram ? `/api/problems/${id}/diagram` : '';
  renderHints(p.hints, p.hintCount);
  $('#results').innerHTML = '<div class="banner info">Edit Solution.java (keep the public API from the header comment), then Run or Submit.</div>';
  loadDesignState();
  applyMode(localStorage.getItem(`mode:${id}`) === 'graded' ? 'graded' : 'design');
  await loadList();
}

function renderHints(hints, count) {
  $('#hint-list').innerHTML = hints.map((h, i) => `<div class="hint"><b>Hint ${i + 1}:</b> ${esc(h)}</div>`).join('') || '<p>No hints used yet.</p>';
  $('#btn-hint').disabled = hints.length >= count;
  $('#btn-hint').textContent = hints.length >= count ? 'No more hints' : `Show next hint (${hints.length}/${count})`;
}

// ---------- results ----------
function renderResult(r, mode) {
  if (r.status === 'no_jdk') return `<div class="banner badb">${esc(r.message)}</div>`;
  if (r.status === 'compile_error') return `<div class="banner badb">Compilation failed</div><pre>${esc(r.message)}</pre>`;
  let html = '';
  const s = r.summary;
  html += `<div class="banner ${r.allPassed ? 'good' : 'badb'}"><b>${s.passed}/${s.total} passed</b> (${mode === 'run' ? 'sample cases only; Submit runs hidden edge + concurrency cases' : 'all hidden cases'}) · ${r.durationMs}ms${r.message ? '<br>' + esc(r.message) : ''}</div>`;
  if (r.bar) html += `<div class="banner ${r.bar.meets ? 'good' : 'info'}">${esc(r.bar.text)}</div>`;
  for (const cat of ['core', 'edge', 'concurrency']) {
    const cs = r.cases.filter((c) => c.category === cat);
    if (!cs.length) continue;
    html += `<h4>${cat} (${cs.filter((c) => c.status === 'PASS').length}/${cs.length})</h4>`;
    html += cs.map((c) => `<div class="case ${c.status}">${c.status} ${esc(c.name)}${c.message ? ' — ' + esc(c.message) : ''}</div>`).join('');
  }
  if (r.console) html += `<h4>Console</h4><pre>${esc(r.console)}</pre>`;
  return html;
}

function renderReview(r) {
  if (r.status === 'disabled') return `<div class="banner info">${esc(r.message)}</div>`;
  if (r.status === 'rate_limited') return `<div class="banner badb">${esc(r.message)}</div>`;
  if (r.status !== 'ok') return `<div class="banner badb">${esc(r.message)}</div>`;
  const v = r.review;
  const scores = Object.entries(v.scores || {}).map(([k, n]) => `<span class="badge">${esc(k)} ${esc(n)}/5</span>`).join(' ');
  const list = (a) => a.length ? `<ul>${a.map((x) => `<li>${esc(x)}</li>`).join('')}</ul>` : '<p>—</p>';
  return `<div class="banner ${v.meetsBar ? 'good' : 'info'}"><b>${esc(v.verdict)}</b> — ${v.meetsBar ? 'meets' : 'below'} the 3+ YOE bar<br>${esc(v.summary)}</div>
    <p>${scores}</p>
    <h4>Strengths</h4>${list(v.strengths)}
    <h4>Issues</h4>${v.issues.length ? `<ul>${v.issues.map((i) => `<li><b>[${esc(i.severity)}] ${esc(i.area)}</b>: ${esc(i.detail)}${i.suggestion ? ' <i>Fix: ' + esc(i.suggestion) + '</i>' : ''}</li>`).join('')}</ul>` : '<p>—</p>'}
    <h4>Missing requirements</h4>${list(v.missingRequirements)}
    <h4>Next steps</h4>${list(v.nextSteps)}
    ${r.testsConsidered ? '' : '<small>Tip: Submit first so the review can use your test results.</small>'}`;
}

async function withBusy(btn, fn) {
  if (busy || !current) return;
  busy = true; document.querySelectorAll('.toolbar button').forEach((b) => b.disabled = true);
  const label = btn.textContent; btn.textContent = 'Working…';
  try { await fn(); } catch (e) { $('#results').innerHTML = `<div class="banner badb">${esc(e.message)}</div>`; }
  finally { busy = false; btn.textContent = label; document.querySelectorAll('.toolbar button').forEach((b) => b.disabled = false); $('#btn-dreveal').disabled = !current.design.submitted; }
}

async function exec(mode) {
  $('#results').innerHTML = '<div class="banner info">Compiling and running…</div>';
  const r = await api(`/api/problems/${current.id}/${mode}`, { method: 'POST', body: { code: editor.getValue() } });
  $('#results').innerHTML = renderResult(r, mode);
  await loadList();
}

$('#btn-run').onclick = (e) => withBusy(e.target, () => exec('run'));
$('#btn-submit').onclick = (e) => withBusy(e.target, () => exec('submit'));
$('#btn-review').onclick = (e) => withBusy(e.target, async () => {
  $('#results').innerHTML = '<div class="banner info">Asking the AI reviewer (may take ~10-30s)…</div>';
  const r = await api(`/api/problems/${current.id}/review`, { method: 'POST', body: { code: editor.getValue() } });
  $('#results').innerHTML = renderReview(r);
});
$('#btn-reveal').onclick = (e) => withBusy(e.target, async () => {
  if (!confirm('Reveal the reference solution? It will be marked as "solved with help" if you pass afterwards.')) return;
  const r = await api(`/api/problems/${current.id}/reveal`, { method: 'POST', body: { confirm: true } });
  $('#results').innerHTML = `<div class="banner info">Reference solution (your draft is kept in the editor's undo history; Reset restores the starter).</div><pre>${esc(r.code)}</pre>`;
});
$('#btn-reset').onclick = (e) => withBusy(e.target, async () => {
  if (!confirm('Discard your code and restore the starter?')) return;
  const r = await api(`/api/problems/${current.id}/reset`, { method: 'POST' });
  editor.setValue(r.starter);
});
$('#btn-hint').onclick = async () => {
  const r = await api(`/api/problems/${current.id}/hints/next`, { method: 'POST' });
  renderHints(r.hints, r.hintCount);
};

editor.onDidChangeModelContent(() => {
  if (!current || mode !== 'graded') return;
  clearTimeout(saveTimer);
  const id = current.id;
  saveTimer = setTimeout(() => api(`/api/problems/${id}/draft`, { method: 'PUT', body: { code: editor.getValue() } }).catch(() => {}), 800);
});

// ---------- tabs ----------
document.querySelectorAll('.ptab').forEach((b) => b.onclick = () => {
  document.querySelectorAll('.ptab').forEach((x) => x.classList.toggle('active', x === b));
  for (const t of ['req', 'diagram', 'hints']) $(`#pane-${t}`).classList.toggle('hidden', t !== b.dataset.t);
});
function showView(name) {
  $('#view-practice').classList.toggle('hidden', name !== 'practice');
  $('#view-study').classList.toggle('hidden', name !== 'study');
  $('#tab-practice').classList.toggle('active', name === 'practice');
  $('#tab-study').classList.toggle('active', name === 'study');
  if (name === 'study' && !$('#study-tree').childElementCount) loadStudy();
}
$('#tab-practice').onclick = () => showView('practice');
$('#tab-study').onclick = () => showView('study');

// ---------- study viewer ----------
function treeHtml(nodes) {
  return nodes.map((n) => n.type === 'dir'
    ? `<div class="tree-dir"><div class="name">▸ ${esc(n.name)}</div><div class="kids hidden">${treeHtml(n.children)}</div></div>`
    : `<div class="tree-file" data-path="${esc(n.path)}">${esc(n.name)}</div>`).join('');
}
async function loadStudy() {
  const tree = await api('/api/study/tree');
  const root = $('#study-tree');
  root.innerHTML = treeHtml(tree);
  root.querySelectorAll('.tree-dir > .name').forEach((el) => el.onclick = () => el.nextElementSibling.classList.toggle('hidden'));
  root.querySelectorAll('.tree-file').forEach((el) => el.onclick = () => openStudyFile(el.dataset.path));
}
async function openStudyFile(p) {
  const f = await api(`/api/study/file?path=${encodeURIComponent(p)}`);
  const box = $('#study-content');
  if (p.endsWith('.md')) {
    const dir = p.split('/').slice(0, -1).join('/');
    box.innerHTML = marked.parse(f.content);
    box.querySelectorAll('img').forEach((img) => {
      const src = img.getAttribute('src');
      if (src && !/^(https?:|data:|\/)/.test(src)) {
        const parts = (dir + '/' + src).split('/'); const out = [];
        for (const seg of parts) { if (seg === '..') out.pop(); else if (seg !== '.') out.push(seg); }
        img.src = `/api/study/raw?path=${encodeURIComponent(out.join('/'))}`;
      }
    });
  } else {
    box.innerHTML = `<h3>${esc(p)}</h3><pre>${esc(f.content)}</pre>`;
  }
}

// ---------- design-first mode ----------
const dfiles = new Map(); // file name -> monaco model
let dactive = null;
let dSaveTimer = null;

function disposeDesignModels() { dfiles.forEach((m) => m.dispose()); dfiles.clear(); dactive = null; }

function addDesignFile(name, content = '') {
  const model = monaco.editor.createModel(content, 'java');
  model.onDidChangeContent(() => scheduleDesignSave());
  dfiles.set(name, model);
}

function loadDesignState() {
  disposeDesignModels();
  const d = current.design;
  const files = d.files && Object.keys(d.files).length ? d.files : { 'Design.java': '' };
  for (const [n, c] of Object.entries(files)) addDesignFile(n, c);
  dactive = [...dfiles.keys()][0];
  $('#notes').value = d.notes || '';
  $('#btn-dreveal').disabled = !d.submitted;
}

function designPayload() {
  const files = {};
  dfiles.forEach((m, n) => { files[n] = m.getValue(); });
  return { files, notes: $('#notes').value };
}

function scheduleDesignSave() {
  if (!current || mode !== 'design') return;
  clearTimeout(dSaveTimer);
  const id = current.id; const body = designPayload();
  dSaveTimer = setTimeout(() => api(`/api/problems/${id}/design/draft`, { method: 'PUT', body }).catch(() => {}), 800);
}
$('#notes').oninput = scheduleDesignSave;

function renderFileBar() {
  $('#filebar').innerHTML = [...dfiles.keys()].map((n) =>
    `<button class="ftab ${n === dactive ? 'active' : ''}" data-f="${esc(n)}">${esc(n)}${dfiles.size > 1 ? ` <span class="x" data-x="${esc(n)}">✕</span>` : ''}</button>`).join('')
    + '<button id="btn-addfile" class="ftab">+ file</button>';
  document.querySelectorAll('#filebar .ftab[data-f]').forEach((b) => b.onclick = (e) => {
    if (e.target.dataset.x) return removeDesignFile(e.target.dataset.x);
    dactive = b.dataset.f; editor.setModel(dfiles.get(dactive)); renderFileBar();
  });
  $('#btn-addfile').onclick = () => {
    let n = (prompt('New file name (e.g. ParkingLot.java):') || '').trim();
    if (!n) return;
    if (!n.endsWith('.java')) n += '.java';
    if (!/^[A-Za-z_][A-Za-z0-9_]*\.java$/.test(n) || dfiles.has(n)) return alert('Invalid or duplicate file name.');
    addDesignFile(n); dactive = n; editor.setModel(dfiles.get(n)); renderFileBar(); scheduleDesignSave();
  };
}

function removeDesignFile(n) {
  if (!confirm(`Delete ${n}?`)) return;
  dfiles.get(n).dispose(); dfiles.delete(n);
  if (dactive === n) dactive = [...dfiles.keys()][0];
  editor.setModel(dfiles.get(dactive)); renderFileBar(); scheduleDesignSave();
}

function refreshDesignDiagram() {
  const ok = current.design.submitted && current.hasDiagram;
  $('#diagram').src = mode === 'design' ? (ok ? `/api/problems/${current.id}/design/diagram` : '') : (current.hasDiagram ? `/api/problems/${current.id}/diagram` : '');
  let lock = $('#diagram-lock');
  if (!lock) { lock = document.createElement('p'); lock.id = 'diagram-lock'; $('#pane-diagram').prepend(lock); }
  lock.textContent = 'Class diagram is hidden until you submit your design.';
  lock.classList.toggle('hidden', mode !== 'design' || current.design.submitted);
  $('#diagram').classList.toggle('hidden', mode === 'design' && !current.design.submitted);
}

function applyMode(m) {
  mode = m;
  localStorage.setItem(`mode:${current.id}`, m);
  const d = m === 'design';
  $('#mode-graded').classList.toggle('active', !d);
  $('#mode-design').classList.toggle('active', d);
  document.querySelectorAll('.g-only').forEach((e) => e.classList.toggle('hidden', d));
  document.querySelectorAll('.d-only').forEach((e) => e.classList.toggle('hidden', !d));
  $('#filebar').classList.toggle('hidden', !d);
  $('#notes').classList.toggle('hidden', !d);
  $('#split-notes').classList.toggle('hidden', !d);
  document.querySelector('.ptab[data-t="hints"]').classList.toggle('hidden', d);
  if (d && !$('#pane-hints').classList.contains('hidden')) document.querySelector('.ptab[data-t="req"]').click();
  refreshDesignDiagram();
  if (d) {
    editor.setModel(dfiles.get(dactive)); renderFileBar();
    $('#results').innerHTML = '<div class="banner info"><b>Design-first:</b> only the requirements are shown. Write your assumptions in the notes box, then define your own classes/interfaces (add files with “+ file”, or keep everything in one). <b>Submit design</b> gets an AI review against a 3+ YOE bar (javac compile check included, no tests). The class diagram and reference solution unlock after you submit.</div>';
  } else {
    editor.setModel(gradedModel);
    $('#results').innerHTML = '<div class="banner info">Edit Solution.java (keep the public API from the header comment), then Run or Submit.</div>';
  }
}
$('#mode-graded').onclick = () => current && mode !== 'graded' && applyMode('graded');
$('#mode-design').onclick = () => current && mode !== 'design' && applyMode('design');

function renderDesignResult(r) {
  let html = '';
  const c = r.compile;
  if (c?.status === 'ok') html += '<div class="banner good">javac: compiled cleanly (not executed; no tests in design-first mode).</div>';
  else if (c?.status === 'compile_error') html += `<div class="banner badb">javac reported errors (informational, not gating):</div><pre>${esc(c.message)}</pre>`;
  else if (c?.status === 'no_jdk') html += `<div class="banner info">${esc(c.message)}</div>`;
  if (r.status === 'ok') {
    html += renderReview({ ...r, testsConsidered: true });
    const q = r.review.clarifyingQuestionsToHaveAsked || [];
    if (q.length) html += `<h4>Questions you could have asked</h4><ul>${q.map((x) => `<li>${esc(x)}</li>`).join('')}</ul>`;
  } else {
    html += renderReview(r);
  }
  return html + '<div class="banner info">Your design is saved. You can now reveal the class diagram and reference solution.</div>';
}

$('#btn-dsubmit').onclick = (e) => withBusy(e.target, async () => {
  const body = designPayload();
  $('#results').innerHTML = '<div class="banner info">Compiling and asking the AI reviewer (may take ~10-30s)…</div>';
  const r = await api(`/api/problems/${current.id}/design/submit`, { method: 'POST', body });
  current.design = r.design;
  refreshDesignDiagram();
  $('#results').innerHTML = renderDesignResult(r);
  await loadList();
});
$('#btn-dreveal').onclick = (e) => withBusy(e.target, async () => {
  if (!confirm('Reveal the reference solution?')) return;
  const r = await api(`/api/problems/${current.id}/design/reveal`, { method: 'POST', body: {} });
  current.design.revealed = true;
  document.querySelector('.ptab[data-t="diagram"]').click();
  $('#results').innerHTML = `<div class="banner info">Reference solution (the class diagram is in the “Class diagram” tab). Note: it uses a fixed API for the graded tests; your design may legitimately differ.</div><pre>${esc(r.code)}</pre>`;
});
$('#btn-dreset').onclick = (e) => withBusy(e.target, async () => {
  if (!confirm('Clear all design files and notes?')) return;
  await api(`/api/problems/${current.id}/design/reset`, { method: 'POST', body: {} });
  current.design.files = null; current.design.notes = '';
  loadDesignState(); editor.setModel(dfiles.get(dactive)); renderFileBar();
});

// ---------- boot ----------
(async () => {
  await loadConfig();
  const list = await loadList();
  const id = location.hash.slice(1);
  const target = list.find((p) => p.id === id) || list[0];
  if (target) await openProblem(target.id);
})();
