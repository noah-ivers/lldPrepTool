import fs from 'node:fs';
import path from 'node:path';

export function createProgressStore(file) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  let state = { problems: {} };
  try {
    state = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (!state.problems) state.problems = {};
  } catch { /* first run or unreadable file: start fresh */ }

  function persist() {
    const tmp = file + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(state, null, 2));
    fs.renameSync(tmp, file);
  }

  function entry(id) {
    const e = state.problems[id];
    if (e && !e.design) e.design = { files: null, notes: '', submitted: false, attempts: 0, lastSubmitAt: null, lastReview: null, compile: null, revealed: false };
    return (state.problems[id] ||= {
      runs: 0, submits: 0, solved: false, solvedWithHelp: false, bestPassed: 0, total: 0,
      hintsUsed: 0, revealed: false, draft: null, lastSubmitAt: null, lastReview: null,
      design: { files: null, notes: '', submitted: false, attempts: 0, lastSubmitAt: null, lastReview: null, compile: null, revealed: false }
    });
  }

  return {
    get: (id) => ({ ...entry(id) }),
    all: () => JSON.parse(JSON.stringify(state.problems)),
    update(id, fn) {
      const e = entry(id);
      fn(e);
      persist();
      return { ...e };
    }
  };
}
