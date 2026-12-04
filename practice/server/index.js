import crypto from 'node:crypto';
import express from 'express';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import dotenv from 'dotenv';
import { findJdk, runJava, compileJava } from './runner.js';
import { createProgressStore } from './progress.js';
import { llmConfig, reviewSolution, reviewDesign } from './llm.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const REPO_ROOT = path.resolve(ROOT, '..');
dotenv.config({ path: path.join(ROOT, '.env') });

const PROBLEMS_DIR = path.join(ROOT, 'problems');
const HARNESS_DIR = path.join(ROOT, 'harness');
const STUDY_ROOTS = ['design-patterns/java', 'oop/java'];
const STUDY_TEXT_EXT = new Set(['.java', '.md', '.puml', '.txt']);
const STUDY_IMAGE_EXT = new Set(['.png', '.jpg', '.jpeg', '.svg', '.gif']);
const MAX_CODE_BYTES = 200_000;

const progress = createProgressStore(path.join(ROOT, 'data', 'progress.json'));
const lastSubmit = new Map(); // problemId -> { hash, testResult }

const app = express();
app.use(express.json({ limit: '1mb' }));

// ---------- problem loading (re-read on every request so adding a folder just works) ----------
function readJson(file) { return JSON.parse(fs.readFileSync(file, 'utf8')); }

function loadProblem(id) {
  if (!/^[a-z0-9][a-z0-9-]*$/.test(id)) return null;
  const dir = path.join(PROBLEMS_DIR, id);
  const metaFile = path.join(dir, 'problem.json');
  if (!fs.existsSync(metaFile)) return null;
  const meta = readJson(metaFile);
  return { ...meta, id, dir };
}

function listProblems() {
  if (!fs.existsSync(PROBLEMS_DIR)) return [];
  return fs.readdirSync(PROBLEMS_DIR, { withFileTypes: true })
    .filter((d) => d.isDirectory())
    .map((d) => { try { return loadProblem(d.name); } catch { return null; } })
    .filter(Boolean)
    .sort((a, b) => (a.order ?? 999) - (b.order ?? 999) || a.title.localeCompare(b.title));
}

const readText = (file) => fs.readFileSync(file, 'utf8');
const starterOf = (p) => readText(path.join(p.dir, 'starter', 'Solution.java'));

function getProblemOr404(req, res) {
  let p = null;
  try { p = loadProblem(req.params.id); } catch (e) { res.status(500).json({ error: `Bad problem.json: ${e.message}` }); return null; }
  if (!p) { res.status(404).json({ error: 'Unknown problem' }); return null; }
  return p;
}

function codeFrom(req, res) {
  const code = req.body?.code;
  if (typeof code !== 'string' || !code.trim()) { res.status(400).json({ error: 'code is required' }); return null; }
  if (Buffer.byteLength(code) > MAX_CODE_BYTES) { res.status(413).json({ error: 'code is too large' }); return null; }
  return code;
}

// ---------- API ----------
app.get('/api/config', (_req, res) => {
  const jdk = findJdk();
  const llm = llmConfig();
  res.json({
    jdk: jdk.error ? { ok: false, message: jdk.error } : { ok: true, version: jdk.version },
    llm: { enabled: llm.enabled, model: llm.enabled ? llm.model : null, host: llm.enabled ? new URL(llm.baseUrl).host : null }
  });
});

app.get('/api/problems', (_req, res) => {
  const all = progress.all();
  res.json(listProblems().map((p) => ({
    id: p.id, title: p.title, difficulty: p.difficulty, patterns: p.patterns || [],
    design: { attempts: all[p.id]?.design?.attempts || 0, verdict: all[p.id]?.design?.lastReview?.verdict || null },
        progress: {
      solved: Boolean(all[p.id]?.solved), solvedWithHelp: Boolean(all[p.id]?.solvedWithHelp),
      bestPassed: all[p.id]?.bestPassed || 0, total: all[p.id]?.total || 0,
      attempts: (all[p.id]?.runs || 0) + (all[p.id]?.submits || 0)
    }
  })));
});

app.get('/api/problems/:id', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  const pr = progress.get(p.id);
  res.json({
    id: p.id, title: p.title, difficulty: p.difficulty, patterns: p.patterns || [],
    requirements: p.requirements, hasDiagram: Boolean(p.diagram),
    starter: starterOf(p),
    draft: pr.draft,
    hintCount: (p.hints || []).length,
    hints: (p.hints || []).slice(0, pr.hintsUsed),
    revealed: pr.revealed,
    progress: pr,
    design: pr.design
  });
});

app.get('/api/problems/:id/diagram', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  const file = p.diagram ? path.resolve(REPO_ROOT, p.diagram) : null;
  const allowed = path.resolve(REPO_ROOT, 'class-diagrams');
  if (!file || !file.startsWith(allowed + path.sep) || !fs.existsSync(file)) return res.status(404).json({ error: 'No diagram' });
  res.sendFile(file);
});

app.put('/api/problems/:id/draft', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  const code = codeFrom(req, res); if (code === null) return;
  progress.update(p.id, (e) => { e.draft = code; });
  res.json({ ok: true });
});

async function execute(req, res, mode) {
  const p = getProblemOr404(req, res); if (!p) return;
  const code = codeFrom(req, res); if (code === null) return;
  const result = await runJava({ code, testDirs: [HARNESS_DIR, path.join(p.dir, 'tests')], mode });
  if (result.status !== 'ok') return res.json(result);

  const { passed, total, byCategory } = result.summary;
  const all = total > 0 && passed === total && !result.timedOut && !result.outputTruncated;
  result.allPassed = all;

  if (mode === 'submit') {
    result.bar = interviewBar(all, byCategory);
    lastSubmit.set(p.id, {
      hash: crypto.createHash('sha256').update(code).digest('hex'),
      testResult: { passed, total, failed: result.cases.filter((c) => c.status !== 'PASS').map((c) => `${c.name}: ${c.message}`.slice(0, 200)) }
    });
  }
  const entry = progress.update(p.id, (e) => {
    e.draft = code;
    if (mode === 'run') e.runs += 1; else e.submits += 1;
    if (mode === 'submit') {
      e.lastSubmitAt = new Date().toISOString();
      e.total = total;
      e.bestPassed = Math.max(e.bestPassed, passed);
      if (all) { e.solved = true; if (e.revealed) e.solvedWithHelp = true; }
    }
  });
  result.progress = entry;
  res.json(result);
}

function interviewBar(all, byCategory) {
  const cat = (k) => byCategory[k] ? `${byCategory[k].passed}/${byCategory[k].total}` : 'n/a';
  const detail = `core ${cat('core')}, edge cases ${cat('edge')}, concurrency ${cat('concurrency')}`;
  return all
    ? { meets: true, text: `Functionally acceptable for a 3+ YOE interview: every hidden test passed (${detail}). Design quality is judged by the AI review.` }
    : { meets: false, text: `Not yet at a 3+ YOE bar: hidden tests failing (${detail}). Interviewers expect edge cases and thread-safety to be handled, not just the happy path.` };
}

app.post('/api/problems/:id/run', (req, res) => execute(req, res, 'run').catch((e) => res.status(500).json({ error: String(e) })));
app.post('/api/problems/:id/submit', (req, res) => execute(req, res, 'submit').catch((e) => res.status(500).json({ error: String(e) })));

app.post('/api/problems/:id/review', async (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  const code = codeFrom(req, res); if (code === null) return;
  const hash = crypto.createHash('sha256').update(code).digest('hex');
  const last = lastSubmit.get(p.id);
  const testResult = last && last.hash === hash ? last.testResult : null;
  const result = await reviewSolution({ problem: p, starter: starterOf(p), code, testResult });
  if (result.status === 'ok') progress.update(p.id, (e) => { e.lastReview = { at: new Date().toISOString(), verdict: result.review.verdict, meetsBar: result.review.meetsBar }; });
  res.json({ ...result, testsConsidered: Boolean(testResult) });
});

app.post('/api/problems/:id/hints/next', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  const hints = p.hints || [];
  const entry = progress.update(p.id, (e) => { if (e.hintsUsed < hints.length) e.hintsUsed += 1; });
  res.json({ hints: hints.slice(0, entry.hintsUsed), hintCount: hints.length });
});

app.post('/api/problems/:id/reveal', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  if (req.body?.confirm !== true) return res.status(400).json({ error: 'Send {"confirm": true} to reveal the reference solution.' });
  progress.update(p.id, (e) => { e.revealed = true; });
  res.json({ code: readText(path.join(p.dir, 'reference', 'Solution.java')), referenceSource: p.referenceSource || null });
});

// ---------- design-first mode ----------
const MAX_DESIGN_FILES = 20;
const MAX_NOTES_CHARS = 8000;

function designFrom(req, res) {
  const { files, notes } = req.body || {};
  if (!files || typeof files !== 'object' || Array.isArray(files)) { res.status(400).json({ error: 'files (name -> content) is required' }); return null; }
  const names = Object.keys(files);
  if (!names.length || names.length > MAX_DESIGN_FILES) { res.status(400).json({ error: `provide 1-${MAX_DESIGN_FILES} files` }); return null; }
  let bytes = 0;
  for (const n of names) {
    if (!/^[A-Za-z_][A-Za-z0-9_]*\.java$/.test(n)) { res.status(400).json({ error: `invalid file name "${n}" (use Name.java)` }); return null; }
    if (typeof files[n] !== 'string') { res.status(400).json({ error: `file ${n} must be a string` }); return null; }
    bytes += Buffer.byteLength(files[n]);
  }
  if (bytes > MAX_CODE_BYTES) { res.status(413).json({ error: 'design is too large' }); return null; }
  if (!names.some((n) => files[n].trim())) { res.status(400).json({ error: 'write some code first' }); return null; }
  if (notes !== undefined && typeof notes !== 'string') { res.status(400).json({ error: 'notes must be a string' }); return null; }
  return { files, notes: (notes || '').slice(0, MAX_NOTES_CHARS) };
}

app.put('/api/problems/:id/design/draft', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  const { files, notes } = req.body || {};
  if (!files || typeof files !== 'object' || typeof (notes ?? '') !== 'string') return res.status(400).json({ error: 'files and notes are required' });
  if (Buffer.byteLength(JSON.stringify(files)) > MAX_CODE_BYTES * 2) return res.status(413).json({ error: 'design is too large' });
  progress.update(p.id, (e) => { e.design.files = files; e.design.notes = (notes || '').slice(0, MAX_NOTES_CHARS); });
  res.json({ ok: true });
});

app.post('/api/problems/:id/design/submit', async (req, res) => {
  try {
    const p = getProblemOr404(req, res); if (!p) return;
    const d = designFrom(req, res); if (!d) return;
    const compile = req.body?.compile === false ? null : await compileJava(d.files);
    const result = await reviewDesign({ problem: p, files: d.files, notes: d.notes, compile });
    const entry = progress.update(p.id, (e) => {
      const g = e.design;
      g.files = d.files; g.notes = d.notes; g.submitted = true; g.attempts += 1;
      g.lastSubmitAt = new Date().toISOString();
      g.compile = compile ? { status: compile.status, message: compile.message || null } : null;
      if (result.status === 'ok') g.lastReview = { at: g.lastSubmitAt, verdict: result.review.verdict, meetsBar: result.review.meetsBar };
    });
    res.json({ compile, ...result, design: entry.design });
  } catch (e) { res.status(500).json({ error: String(e) }); }
});

// Class diagram and reference solution stay locked until a design has been submitted.
app.get('/api/problems/:id/design/diagram', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  if (!progress.get(p.id).design.submitted) return res.status(403).json({ error: 'Submit your design first.' });
  const file = p.diagram ? path.resolve(REPO_ROOT, p.diagram) : null;
  const allowed = path.resolve(REPO_ROOT, 'class-diagrams');
  if (!file || !file.startsWith(allowed + path.sep) || !fs.existsSync(file)) return res.status(404).json({ error: 'No diagram' });
  res.sendFile(file);
});

app.post('/api/problems/:id/design/reveal', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  if (!progress.get(p.id).design.submitted) return res.status(403).json({ error: 'Submit your design first.' });
  progress.update(p.id, (e) => { e.design.revealed = true; });
  res.json({ code: readText(path.join(p.dir, 'reference', 'Solution.java')), referenceSource: p.referenceSource || null, hasDiagram: Boolean(p.diagram) });
});

app.post('/api/problems/:id/design/reset', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  progress.update(p.id, (e) => { e.design.files = null; e.design.notes = ''; });
  res.json({ ok: true });
});

app.post('/api/problems/:id/reset', (req, res) => {
  const p = getProblemOr404(req, res); if (!p) return;
  progress.update(p.id, (e) => { e.draft = null; });
  res.json({ starter: starterOf(p) });
});

// ---------- read-only study viewer (design-patterns/java, oop/java) ----------
function studyPath(rel) {
  if (typeof rel !== 'string') return null;
  const abs = path.resolve(REPO_ROOT, rel);
  for (const root of STUDY_ROOTS) {
    const r = path.resolve(REPO_ROOT, root);
    if (abs === r || abs.startsWith(r + path.sep)) return abs;
  }
  return null;
}

function buildTree(absDir) {
  const out = [];
  for (const d of fs.readdirSync(absDir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    const full = path.join(absDir, d.name);
    const rel = path.relative(REPO_ROOT, full).split(path.sep).join('/');
    if (d.isDirectory()) {
      const children = buildTree(full);
      if (children.length) out.push({ name: d.name, path: rel, type: 'dir', children });
    } else if (STUDY_TEXT_EXT.has(path.extname(d.name).toLowerCase())) {
      out.push({ name: d.name, path: rel, type: 'file' });
    }
  }
  return out;
}

app.get('/api/study/tree', (_req, res) => {
  res.json(STUDY_ROOTS.filter((r) => fs.existsSync(path.join(REPO_ROOT, r)))
    .map((r) => ({ name: r, path: r, type: 'dir', children: buildTree(path.join(REPO_ROOT, r)) })));
});

app.get('/api/study/file', (req, res) => {
  const abs = studyPath(req.query.path);
  if (!abs || !STUDY_TEXT_EXT.has(path.extname(abs).toLowerCase()) || !fs.existsSync(abs)) return res.status(404).json({ error: 'Not found' });
  if (fs.statSync(abs).size > 400_000) return res.status(413).json({ error: 'File too large' });
  res.json({ path: req.query.path, content: readText(abs) });
});

app.get('/api/study/raw', (req, res) => {
  const abs = studyPath(req.query.path);
  if (!abs || !STUDY_IMAGE_EXT.has(path.extname(abs).toLowerCase()) || !fs.existsSync(abs)) return res.status(404).end();
  res.sendFile(abs);
});

app.get('/api/progress', (_req, res) => res.json(progress.all()));

// ---------- static frontend (after `npm run build`) ----------
const dist = path.join(ROOT, 'dist');
if (fs.existsSync(dist)) {
  app.use(express.static(dist));
  app.get(/^\/(?!api\/).*/, (_req, res) => res.sendFile(path.join(dist, 'index.html')));
}

app.use((err, _req, res, _next) => {
  console.error(err);
  res.status(500).json({ error: err.message || 'Internal error' });
});

const port = Number(process.env.PORT) || 3001;
app.listen(port, '127.0.0.1', () => {
  const jdk = findJdk();
  console.log(`LLD practice API on http://127.0.0.1:${port}`);
  console.log(jdk.error ? `! ${jdk.error}` : `JDK: ${jdk.version}`);
  console.log(llmConfig().enabled ? `AI review: enabled (${llmConfig().model})` : 'AI review: disabled (no LLM key in practice/.env)');
  if (fs.existsSync(dist)) console.log('Serving built UI from dist/');
});
