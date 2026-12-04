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
let busy = false;
let saveTimer = null;
let config = null;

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
  editor.setValue(p.draft ?? p.starter);
  $('#pane-req').innerHTML = `<h3>${esc(p.title)}</h3><ul>${p.requirements.map((r) => `<li>${marked.parseInline(r)}</li>`).join('')}</ul>`;
  $('#diagram').src = p.hasDiagram ? `/api/problems/${id}/diagram` : '';
  renderHints(p.hints, p.hintCount);
  $('#results').innerHTML = '<div class="banner info">Edit Solution.java (keep the public API from the header comment), then Run or Submit.</div>';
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
  finally { busy = false; btn.textContent = label; document.querySelectorAll('.toolbar button').forEach((b) => b.disabled = false); }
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
  if (!current) return;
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

// ---------- boot ----------
(async () => {
  await loadConfig();
  const list = await loadList();
  const id = location.hash.slice(1);
  const target = list.find((p) => p.id === id) || list[0];
  if (target) await openProblem(target.id);
})();
