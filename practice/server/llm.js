import crypto from 'node:crypto';

const MAX_CODE_CHARS = 40_000;
const MAX_ATTEMPTS = 3;
const MAX_AUTO_WAIT_S = 30;
const cache = new Map();

export function llmConfig() {
  const baseUrl = (process.env.LLM_BASE_URL || '').trim().replace(/\/+$/, '');
  const apiKey = (process.env.LLM_API_KEY || '').trim();
  const model = (process.env.LLM_MODEL || '').trim();
  return { baseUrl, apiKey, model, enabled: Boolean(baseUrl && apiKey && model) };
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function buildPrompt({ problem, starter, code, testResult }) {
  const system = [
    'You are a staff software engineer conducting a low-level-design (LLD) interview for candidates with 3+ years of experience.',
    'Review the candidate\'s Java solution strictly but constructively. The hidden functional tests have already been run; their result is provided.',
    'Judge against what a 3+ YOE hire should show: SOLID, sensible design patterns (not pattern-for-pattern\'s-sake), extensibility, naming/encapsulation, concurrency correctness, and coverage of every stated requirement.',
    'Respond with ONLY one JSON object, no prose and no markdown fences, with exactly this shape:',
    '{"verdict":"strong_hire|hire|borderline|no_hire","meetsBar":true|false,"summary":"2-3 sentences",',
    '"scores":{"solid":{"score":1-5,"comment":""},"patterns":{...},"extensibility":{...},"naming":{...},"concurrency":{...},"requirements":{...}},',
    '"strengths":["..."],"issues":[{"severity":"high|medium|low","area":"","detail":"","suggestion":""}],',
    '"missingRequirements":["..."],"nextSteps":["..."]}',
    'Be specific: reference class and method names from the candidate code. Keep each string concise.'
  ].join('\n');

  const tests = testResult
    ? `Hidden test result: ${testResult.passed}/${testResult.total} passed. Failed cases: ${(testResult.failed || []).join('; ') || 'none'}.`
    : 'Hidden test result: not provided.';

  const user = [
    `# Problem: ${problem.title}`,
    '## Requirements', ...problem.requirements.map((r, i) => `${i + 1}. ${r}`),
    '## Rubric for this problem', ...problem.rubric.map((r) => `- ${r}`),
    '## API skeleton and contract given to the candidate', '```java', starter.slice(0, 6000), '```',
    `## ${tests}`,
    '## Candidate solution (Solution.java)', '```java', code.slice(0, MAX_CODE_CHARS), '```'
  ].join('\n');
  return { system, user };
}

function extractJson(text) {
  const cleaned = text.replace(/^```(?:json)?\s*/i, '').replace(/```\s*$/i, '').trim();
  try { return JSON.parse(cleaned); } catch { /* fall through */ }
  const start = cleaned.indexOf('{');
  const end = cleaned.lastIndexOf('}');
  if (start >= 0 && end > start) return JSON.parse(cleaned.slice(start, end + 1));
  throw new Error('model did not return JSON');
}

function normalize(raw) {
  const arr = (v) => (Array.isArray(v) ? v.map(String) : []);
  const verdicts = ['strong_hire', 'hire', 'borderline', 'no_hire'];
  const scores = {};
  for (const k of ['solid', 'patterns', 'extensibility', 'naming', 'concurrency', 'requirements']) {
    const s = raw.scores?.[k] || {};
    scores[k] = { score: Math.max(1, Math.min(5, Number(s.score) || 1)), comment: String(s.comment || '') };
  }
  return {
    verdict: verdicts.includes(raw.verdict) ? raw.verdict : 'borderline',
    meetsBar: Boolean(raw.meetsBar),
    summary: String(raw.summary || ''),
    scores,
    strengths: arr(raw.strengths),
    issues: (Array.isArray(raw.issues) ? raw.issues : []).map((i) => ({
      severity: ['high', 'medium', 'low'].includes(i?.severity) ? i.severity : 'medium',
      area: String(i?.area || ''), detail: String(i?.detail || ''), suggestion: String(i?.suggestion || '')
    })),
    missingRequirements: arr(raw.missingRequirements),
    nextSteps: arr(raw.nextSteps)
  };
}

function retryAfterSeconds(res) {
  const h = res.headers.get('retry-after');
  const n = h ? Number(h) : NaN;
  return Number.isFinite(n) ? n : null;
}

async function callOnce(cfg, prompt) {
  const res = await fetch(`${cfg.baseUrl}/chat/completions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${cfg.apiKey}` },
    body: JSON.stringify({
      model: cfg.model,
      temperature: 0.2,
      messages: [{ role: 'system', content: prompt.system }, { role: 'user', content: prompt.user }]
    }),
    signal: AbortSignal.timeout(90_000)
  });
  return res;
}

const DISABLED_MESSAGE = 'AI review is off: set LLM_BASE_URL, LLM_API_KEY and LLM_MODEL in practice/.env (see .env.example) and restart. Tests, hints and reference solutions work without it.';

/** Shared retrying LLM call. Returns { status: 'ok'|'disabled'|'rate_limited'|'error', review?, ... }; never throws. */
async function runReview({ cacheKey, prompt, normalizeFn }) {
  const cfg = llmConfig();
  if (!cfg.enabled) return { status: 'disabled', message: DISABLED_MESSAGE };
  const key = crypto.createHash('sha256').update(`${cfg.model}\n${cacheKey}`).digest('hex');
  if (cache.has(key)) return { status: 'ok', review: cache.get(key), cached: true };

  let lastWait = null;
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    let res;
    try {
      res = await callOnce(cfg, prompt);
    } catch (e) {
      if (attempt === MAX_ATTEMPTS) return { status: 'error', message: `Could not reach the LLM endpoint: ${e.message}` };
      await sleep(1500 * attempt);
      continue;
    }

    if (res.status === 429 || res.status >= 500) {
      const wait = retryAfterSeconds(res) ?? 4 * attempt;
      lastWait = wait;
      if (res.status === 429 && (wait > MAX_AUTO_WAIT_S || attempt === MAX_ATTEMPTS)) {
        return {
          status: 'rate_limited',
          retryAfterSeconds: Math.ceil(wait),
          message: `The LLM provider rate-limited this request (HTTP 429). Free-tier keys have per-minute and per-day caps; wait about ${Math.ceil(wait)}s and press "AI review" again. Your test results are unaffected.`
        };
      }
      if (attempt === MAX_ATTEMPTS) return { status: 'error', message: `LLM provider error (HTTP ${res.status}). Try again shortly.` };
      await sleep(wait * 1000);
      continue;
    }

    if (!res.ok) {
      let detail = '';
      try { detail = (await res.text()).slice(0, 300); } catch { /* ignore */ }
      const hint = res.status === 401 || res.status === 403 ? ' (check LLM_API_KEY)' : res.status === 404 ? ' (check LLM_MODEL and LLM_BASE_URL)' : '';
      return { status: 'error', message: `LLM request failed with HTTP ${res.status}${hint}. ${detail}` };
    }

    try {
      const body = await res.json();
      const content = body.choices?.[0]?.message?.content;
      if (!content) throw new Error('empty response');
      const review = normalizeFn(extractJson(content));
      cache.set(key, review);
      return { status: 'ok', review };
    } catch (e) {
      if (attempt === MAX_ATTEMPTS) return { status: 'error', message: `The model returned an unreadable response: ${e.message}` };
      await sleep(1000);
    }
  }
  return { status: 'rate_limited', retryAfterSeconds: lastWait ?? 30, message: 'Rate limited; try again in a bit.' };
}

export function reviewSolution({ problem, starter, code, testResult }) {
  return runReview({
    cacheKey: `${problem.id}\n${code}\n${JSON.stringify(testResult || {})}`,
    prompt: buildPrompt({ problem, starter, code, testResult }),
    normalizeFn: normalize
  });
}

// ---------- design-first review ----------
const DESIGN_AREAS = ['requirements', 'entities', 'solid', 'patterns', 'extensibility', 'concurrency', 'codeQuality'];

function buildDesignPrompt({ problem, files, notes, compile }) {
  const system = [
    'You are a staff software engineer conducting a design-first low-level-design (LLD) interview for candidates with 3+ years of experience.',
    'The candidate was given ONLY the vague requirements (no class skeleton, no method signatures). They wrote their own assumptions/notes and Java classes/interfaces. Nothing was executed against tests; a javac result may be provided.',
    'Review strictly but constructively against the problem rubric and a 3+ YOE hire bar: requirements coverage, entity and relationship choices, SOLID, appropriate design patterns (not pattern-for-pattern\'s-sake), extensibility, concurrency/thread-safety, and code quality. Also judge whether the notes show good requirement clarification and stated assumptions. Missing pieces (e.g. no concurrency handling when the problem needs it) must lower the score.',
    'Respond with ONLY one JSON object, no prose and no markdown fences, with exactly this shape:',
    '{"verdict":"strong_hire|hire|borderline|no_hire","meetsBar":true|false,"summary":"2-3 sentences",',
    '"scores":{"requirements":{"score":1-5,"comment":""},"entities":{...},"solid":{...},"patterns":{...},"extensibility":{...},"concurrency":{...},"codeQuality":{...}},',
    '"strengths":["..."],"issues":[{"severity":"high|medium|low","area":"","detail":"","suggestion":""}],',
    '"missingRequirements":["..."],"clarifyingQuestionsToHaveAsked":["..."],"nextSteps":["..."]}',
    'Be specific: reference class and method names from the candidate code. Keep each string concise.'
  ].join('\n');

  const compileText = !compile ? 'javac: not run.'
    : compile.status === 'ok' ? 'javac: compiled cleanly.'
    : compile.status === 'compile_error' ? `javac errors:\n${String(compile.message).slice(0, 1500)}`
    : 'javac: not available.';

  let budget = MAX_CODE_CHARS;
  const fileBlocks = [];
  for (const [name, content] of Object.entries(files)) {
    const body = content.slice(0, Math.max(0, budget));
    budget -= body.length;
    fileBlocks.push(`### ${name}`, '```java', body, '```');
  }

  const user = [
    `# Problem: ${problem.title}`,
    '## Requirements given to the candidate', ...problem.requirements.map((r, i) => `${i + 1}. ${r}`),
    '## Rubric for this problem', ...problem.rubric.map((r) => `- ${r}`),
    '## Candidate notes / assumptions', notes.trim() ? notes.slice(0, 6000) : '(none written)',
    `## ${compileText}`,
    '## Candidate code', ...fileBlocks
  ].join('\n');
  return { system, user };
}

function normalizeDesign(raw) {
  const arr = (v) => (Array.isArray(v) ? v.map(String) : []);
  const base = normalize({ ...raw, scores: {} });
  const scores = {};
  for (const k of DESIGN_AREAS) {
    const s = raw.scores?.[k] || {};
    scores[k] = { score: Math.max(1, Math.min(5, Number(s.score) || 1)), comment: String(s.comment || '') };
  }
  return { ...base, scores, clarifyingQuestionsToHaveAsked: arr(raw.clarifyingQuestionsToHaveAsked) };
}

export function reviewDesign({ problem, files, notes, compile }) {
  return runReview({
    cacheKey: `design\n${problem.id}\n${JSON.stringify(files)}\n${notes}\n${compile?.status || ''}`,
    prompt: buildDesignPrompt({ problem, files, notes, compile }),
    normalizeFn: normalizeDesign
  });
}