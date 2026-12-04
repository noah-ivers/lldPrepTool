// Proves the hidden tests are meaningful for every problem:
//   1. the reference solution passes ALL tests (run + submit)
//   2. the untouched starter skeleton fails
//   3. each deliberately broken variant of the reference (problem.json "mutations") fails
// Usage: npm run validate [problem-id ...]
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { findJdk, runJava } from '../server/runner.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const HARNESS = path.join(ROOT, 'harness');
const only = process.argv.slice(2);

const jdk = findJdk();
if (jdk.error) { console.error(jdk.error); process.exit(2); }
console.log(`Using ${jdk.version}\n`);

let failures = 0;
const fail = (msg) => { failures++; console.log(`  FAIL  ${msg}`); };
const ok = (msg) => console.log(`  ok    ${msg}`);
const warn = (msg) => console.log(`  warn  ${msg}`);

function mutate(source, replacements) {
  let out = source;
  for (const [find, replace] of replacements) {
    if (!out.includes(find)) throw new Error(`mutation target not found: ${find}`);
    out = out.split(find).join(replace);
  }
  return out;
}

const ids = fs.readdirSync(path.join(ROOT, 'problems'), { withFileTypes: true })
  .filter((d) => d.isDirectory() && fs.existsSync(path.join(ROOT, 'problems', d.name, 'problem.json')))
  .map((d) => d.name)
  .filter((id) => !only.length || only.includes(id));

for (const id of ids) {
  const dir = path.join(ROOT, 'problems', id);
  const meta = JSON.parse(fs.readFileSync(path.join(dir, 'problem.json'), 'utf8'));
  const testDirs = [HARNESS, path.join(dir, 'tests')];
  const reference = fs.readFileSync(path.join(dir, 'reference', 'Solution.java'), 'utf8');
  const starter = fs.readFileSync(path.join(dir, 'starter', 'Solution.java'), 'utf8');
  console.log(`${id} (${meta.title})`);

  for (const f of [meta.diagram && path.join(ROOT, '..', meta.diagram), meta.referenceSource && path.join(ROOT, '..', meta.referenceSource)].filter(Boolean)) {
    if (!fs.existsSync(f)) fail(`referenced path missing: ${f}`);
  }

  for (const mode of ['run', 'submit']) {
    const r = await runJava({ code: reference, testDirs, mode });
    if (r.status !== 'ok') { fail(`reference ${mode}: ${r.status} ${r.message || ''}`); continue; }
    const bad = r.cases.filter((c) => c.status !== 'PASS');
    if (!r.cases.length || bad.length) fail(`reference ${mode}: ${r.summary.passed}/${r.summary.total} - ${bad.map((c) => `${c.name}: ${c.message}`).join(' | ')}`);
    else ok(`reference passes ${mode} (${r.summary.passed}/${r.summary.total}, ${r.durationMs}ms)`);
  }

  const s = await runJava({ code: starter, testDirs, mode: 'submit' });
  if (s.status === 'compile_error') fail(`starter does not compile: ${s.message}`);
  else if (s.status === 'ok' && s.summary.passed < s.summary.total) ok(`starter fails as expected (${s.summary.passed}/${s.summary.total})`);
  else fail('starter skeleton unexpectedly passes');

  for (const m of meta.mutations || []) {
    let code;
    try { code = mutate(reference, m.replacements); } catch (e) { fail(`mutation "${m.name}": ${e.message}`); continue; }
    const attempts = m.flaky ? 5 : 1;
    let caught = null;
    for (let i = 0; i < attempts && !caught; i++) {
      const r = await runJava({ code, testDirs, mode: 'submit' });
      if (r.status === 'compile_error') { fail(`mutation "${m.name}" does not compile: ${r.message}`); caught = 'compile'; break; }
      if (r.status === 'ok' && r.summary.passed < r.summary.total) caught = r.cases.find((c) => c.status !== 'PASS')?.name;
    }
    if (caught === 'compile') continue;
    if (caught) ok(`broken variant "${m.name}" is rejected (${caught})`);
    else if (m.flaky) warn(`broken variant "${m.name}" slipped through in ${attempts} tries (race is probabilistic)`);
    else fail(`broken variant "${m.name}" PASSED all tests`);
  }
  console.log();
}

console.log(failures ? `${failures} validation failure(s)` : 'All validations passed');
process.exit(failures ? 1 : 0);
