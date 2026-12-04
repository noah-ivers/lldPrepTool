# LLD Java Practice Sandbox

A local web app to practice the low-level-design problems in Java: write `Solution.java` in a Monaco editor, **Run** it against sample cases or **Submit** it against hidden tests (core, edge cases, concurrency), get hints, reveal the reference, and optionally get an AI design review. Nothing is deployed; everything runs on `127.0.0.1`.

## Setup

1. **JDK 17+** (`javac` and `java`): `winget install Microsoft.OpenJDK.17` (then restart your terminal; the server also searches `JAVA_HOME` and standard install folders).
2. **Node.js 18+**: `winget install OpenJS.NodeJS.LTS`.
3. ```
   cd practice
   npm install
   copy .env.example .env      # optional, enables AI review
   npm run dev
   ```
   Open http://localhost:5173 (API on :3001). On PowerShell with script execution disabled use `npm.cmd`.

Production-style: `npm run build` then `npm start` serves everything from http://127.0.0.1:3001.

### AI review (optional, free)

Create a free key in Google AI Studio and put it in `practice/.env` (gitignored):

```
LLM_BASE_URL=https://generativelanguage.googleapis.com/v1beta/openai/
LLM_API_KEY=your-key
LLM_MODEL=gemini-2.5-flash
```
Any OpenAI-compatible endpoint works (a Groq preset is in `.env.example`). Without a key, the AI button explains how to enable it and everything else still works. On HTTP 429 (free-tier limits) the server retries briefly, then shows a "wait ~Ns and try again" message; test results are unaffected. Restart the server after editing `.env`.

## How it works

- You edit one file, `Solution.java` (default package, keep the public API in the header comment). The server copies it with the hidden `Harness.java` and `harness/TestKit.java` into a temp dir, runs `javac`, then `java` (256 MB heap, 8 s per case, 60 s overall, 200 KB output cap).
- **Run** = sample cases only. **Submit** = every case; passing all of them marks the problem solved and states whether it meets the functional bar for a 3+ YOE interview (core + edge + concurrency all green).
- Reveal reference asks for confirmation and marks a later pass as "solved with help".
- Progress and drafts: `practice/data/progress.json` (gitignored).
- **Study** tab: read-only browser for `design-patterns/java` and `oop/java`.

## Design-first mode

Real interviews don't hand you a skeleton. Use the **Graded / Design-first** toggle in the toolbar (remembered per problem):

- Only the requirements are shown: no starter code, no class diagram, no hints. Write assumptions/clarifications in the **notes** box and your own classes/interfaces in the editor (single file, or add more with **+ file**; each file `Name.java`, default package).
- **Submit design** runs a `javac` compile check (informational only, never gating, nothing is executed) and sends notes + code to the AI reviewer for a structured review against the problem rubric and a 3+ YOE bar: requirements coverage, entities/relationships, SOLID, patterns, extensibility, concurrency, code quality, a verdict, and clarifying questions you could have asked. Without an LLM key you get the compile check and a note on enabling AI.
- After the first submit, **Reveal solution** and the **Class diagram** tab unlock. The reference solution uses the graded mode's fixed API, so a different design can still be correct.
- Attempts, notes, files and the last verdict are saved in `progress.json` (separate from graded progress). API: `PUT /api/problems/:id/design/draft`, `POST .../design/submit|reveal|reset`, `GET .../design/diagram`.

## Adding a problem

Create `practice/problems/<id>/` (no code changes needed; refresh the page):

```
problem.json
starter/Solution.java     fixed API skeleton (stubs throw UnsupportedOperationException)
reference/Solution.java   passing solution
tests/Harness.java        class Harness { main -> TestKit.main(args, Harness::register) }
```
`problem.json` fields: `title`, `difficulty`, `order`, `patterns[]`, `requirements[]`, `diagram` (repo-relative path under `class-diagrams/`), `referenceSource` (original repo path), `hints[]` (shown progressively), `rubric[]` (used by the AI reviewer), `mutations[]`.

Register cases with `TestKit.add(category, name, sample, body)` where category is `core`, `edge` or `concurrency`; `sample=true` cases run on **Run**. Each mutation is `{ "name", "replacements": [["find","replace"]], "flaky": false }` — a deliberately broken variant of the reference that the tests must reject. Mark race-condition mutations `"flaky": true` (retried).

Check with `npm run validate [id]`: every reference must pass all tests, every starter must fail, every mutation must be caught.

## Caveats

- Your code runs as a normal local process with your privileges; the temp dir and timeouts are not a hard sandbox. Only run code you wrote.
- The bundled reference solutions are adaptations with a fixed test API, not the repo's original sources (see `referenceSource`).
