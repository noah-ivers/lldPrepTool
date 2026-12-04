import { spawn, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const COMPILE_TIMEOUT_MS = 30_000;
const RUN_TIMEOUT_MS = 60_000;
const OUTPUT_CAP = 200_000;
const CONSOLE_CAP = 20_000;

let cachedJdk;

function candidateBinDirs() {
  const dirs = [];
  if (process.env.JAVA_HOME) dirs.push(path.join(process.env.JAVA_HOME, 'bin'));
  dirs.push(''); // PATH
  if (process.platform === 'win32') {
    for (const root of ['C:\\Program Files\\Microsoft', 'C:\\Program Files\\Java', 'C:\\Program Files\\Eclipse Adoptium', 'C:\\Program Files\\Amazon Corretto']) {
      if (!fs.existsSync(root)) continue;
      for (const d of fs.readdirSync(root)) {
        const bin = path.join(root, d, 'bin');
        if (fs.existsSync(path.join(bin, 'javac.exe'))) dirs.push(bin);
      }
    }
  }
  return dirs;
}

/** Finds a JDK 17+ (javac + java). Returns { javac, java, version } or { error }. */
export function findJdk(force = false) {
  if (cachedJdk && !force) return cachedJdk;
  const exe = process.platform === 'win32' ? '.exe' : '';
  let lastSeen = null;
  for (const dir of candidateBinDirs()) {
    const javac = dir ? path.join(dir, 'javac' + exe) : 'javac';
    const java = dir ? path.join(dir, 'java' + exe) : 'java';
    const r = spawnSync(javac, ['-version'], { encoding: 'utf8' });
    if (r.error || r.status !== 0) continue;
    const text = `${r.stdout}${r.stderr}`.trim();
    const m = text.match(/javac\s+(\d+)/);
    const major = m ? parseInt(m[1], 10) : 0;
    lastSeen = text;
    if (major >= 17) return (cachedJdk = { javac, java, version: text, major });
  }
  return {
    error: lastSeen
      ? `Found "${lastSeen}" but JDK 17 or newer is required. Install one: winget install Microsoft.OpenJDK.17`
      : 'No JDK found (javac is not on PATH / JAVA_HOME). Install one: winget install Microsoft.OpenJDK.17, then restart your terminal.'
  };
}

function runProcess(cmd, args, { cwd, timeoutMs, capBytes }) {
  return new Promise((resolve) => {
    const child = spawn(cmd, args, { cwd, stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true });
    let stdout = '';
    let stderr = '';
    let timedOut = false;
    let truncated = false;
    const kill = () => { try { child.kill('SIGKILL'); } catch { /* already gone */ } };
    const timer = setTimeout(() => { timedOut = true; kill(); }, timeoutMs);
    const onData = (which) => (chunk) => {
      if (stdout.length + stderr.length > capBytes) { truncated = true; kill(); return; }
      if (which === 'out') stdout += chunk.toString('utf8'); else stderr += chunk.toString('utf8');
    };
    child.stdout.on('data', onData('out'));
    child.stderr.on('data', onData('err'));
    child.on('error', (e) => { clearTimeout(timer); resolve({ stdout, stderr: stderr + String(e), code: -1, timedOut, truncated }); });
    child.on('close', (code) => { clearTimeout(timer); resolve({ stdout, stderr, code, timedOut, truncated }); });
  });
}

function parseCases(stdout) {
  const cases = [];
  const consoleLines = [];
  for (const line of stdout.split(/\r?\n/)) {
    if (line.startsWith('@@CASE\t')) {
      const [, category, status, name, ...rest] = line.split('\t');
      cases.push({ category, status, name, message: rest.join('\t') });
    } else if (line.length) {
      consoleLines.push(line);
    }
  }
  return { cases, consoleText: consoleLines.join('\n') };
}

function summarize(cases) {
  const byCategory = {};
  for (const c of cases) {
    const b = (byCategory[c.category] ||= { passed: 0, total: 0 });
    b.total += 1;
    if (c.status === 'PASS') b.passed += 1;
  }
  const passed = cases.filter((c) => c.status === 'PASS').length;
  return { passed, total: cases.length, byCategory };
}

/** Compile-only check of free-form files (name -> content). Never runs the code. */
export async function compileJava(files) {
  const jdk = findJdk();
  if (jdk.error) return { status: 'no_jdk', message: jdk.error };
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'lld-design-'));
  try {
    const names = Object.keys(files);
    for (const n of names) fs.writeFileSync(path.join(tmp, n), files[n], 'utf8');
    fs.mkdirSync(path.join(tmp, 'out'));
    const r = await runProcess(jdk.javac, ['-encoding', 'UTF-8', '-Xlint:none', '-proc:none', '-d', 'out', ...names], {
      cwd: tmp, timeoutMs: COMPILE_TIMEOUT_MS, capBytes: OUTPUT_CAP
    });
    if (r.code === 0) return { status: 'ok' };
    const text = (r.stderr || r.stdout || 'Compilation failed').split(tmp + path.sep).join('');
    return { status: 'compile_error', message: r.timedOut ? 'Compilation timed out.' : text.slice(0, CONSOLE_CAP) };
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
}

/**
 * Compiles `files` (name -> content, plus every *.java in testDirs) in an isolated temp dir and
 * runs the hidden Harness. mode: 'run' (sample cases) | 'submit' (everything).
 */
export async function runJava({ code, testDirs, mode }) {
  const jdk = findJdk();
  if (jdk.error) return { status: 'no_jdk', message: jdk.error };

  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'lld-'));
  const started = Date.now();
  try {
    fs.writeFileSync(path.join(tmp, 'Solution.java'), code, 'utf8');
    const sources = ['Solution.java'];
    for (const dir of testDirs) {
      for (const f of fs.readdirSync(dir)) {
        if (!f.endsWith('.java')) continue;
        fs.copyFileSync(path.join(dir, f), path.join(tmp, f));
        sources.push(f);
      }
    }
    fs.mkdirSync(path.join(tmp, 'out'));

    const compile = await runProcess(jdk.javac, ['-encoding', 'UTF-8', '-Xlint:none', '-d', 'out', ...sources], {
      cwd: tmp, timeoutMs: COMPILE_TIMEOUT_MS, capBytes: OUTPUT_CAP
    });
    if (compile.code !== 0) {
      const text = (compile.stderr || compile.stdout || 'Compilation failed').split(tmp + path.sep).join('');
      return {
        status: 'compile_error',
        message: compile.timedOut ? 'Compilation timed out.' : text.slice(0, CONSOLE_CAP),
        durationMs: Date.now() - started
      };
    }

    const run = await runProcess(jdk.java, ['-Xmx256m', '-Xss2m', '-XX:+UseSerialGC', '-cp', 'out', 'Harness', mode], {
      cwd: tmp, timeoutMs: RUN_TIMEOUT_MS, capBytes: OUTPUT_CAP
    });
    const { cases, consoleText } = parseCases(run.stdout);
    const result = {
      status: 'ok',
      mode,
      cases,
      summary: summarize(cases),
      console: (consoleText + (run.stderr ? '\n' + run.stderr : '')).trim().slice(0, CONSOLE_CAP),
      timedOut: run.timedOut,
      outputTruncated: run.truncated,
      durationMs: Date.now() - started
    };
    if (run.timedOut) result.message = `Run exceeded ${RUN_TIMEOUT_MS / 1000}s and was killed (infinite loop or deadlock?).`;
    if (run.truncated) result.message = 'Output exceeded the size cap and the run was killed (printing in a loop?).';
    if (!cases.length && !result.message) result.message = 'The harness produced no results (did System.exit run, or did the JVM crash?).';
    return result;
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
}
