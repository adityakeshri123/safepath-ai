# Coding & Documenting Guidelines

How we write and document code in SafePath AI. These are **code-level** rules — file
structure, comments, logging, config, testability. They complement, and never override,
the higher-level rules in [`engineering-principles.md`](engineering-principles.md)
(architecture, API contract, Docker, PR gate).

> Every persona in `.claude/agents/` follows these. When a rule can't be met as written
> (framework idiom differs, generated code, etc.), match the *intent* and note why.

---

## 1. One file per feature

Split code as much as is reasonable — one file per feature or per tight cluster of
related features. A file should have a single, nameable responsibility.

- **Python (`ai-service`)** — one module per concern, as we already do:
  `training/osm.py`, `training/label.py`, `training/precompute.py`, `app/predict.py`,
  `app/scoring.py`, `app/news_extract.py`. A new data source or feature family → a new
  module, not another `if` branch in an existing one.
- **Spring (`road-intelligence-service`)** — one controller / service / DTO record per
  feature area; keep `controller/`, `service/`, `dto/`, `domain/` cleanly layered.
- **Android (`apps/android`)** — one file per screen, ViewModel, or capability
  (`ui/map/MapScreen.kt`, `ui/map/MapViewModel.kt`, `ai/GemmaExplainer.kt`,
  `ai/ExplanationStore.kt`).
- **Dashboard (`apps/dashboard`)** — one component per file under `src/components/`;
  one concern per file under `src/api/`.

Rule of thumb: if a file needs "and" to describe it, split it. Prefer many small,
focused files over a few large ones.

---

## 2. File header comment (the "what & why")

**Every file starts with a long comment** explaining, in detail:

1. **What** the feature is.
2. **Why** it exists / what problem it solves.
3. The **use cases** it covers (and notable ones it deliberately does not).
4. Key **collaborators** (what calls it, what it calls) and any contract it must match.

This already exists in the codebase — e.g. `app/main.py`'s module docstring names the
service, its caller, the contract doc it matches, and the startup/fallback behaviour.
Match that bar everywhere.

- **Python** — module-level `"""docstring"""` as the first statement.
- **Kotlin / Java** — top-of-file KDoc/Javadoc block (`/** … */`) above the package or
  first declaration.
- **TypeScript / React** — a block comment (`/** … */`) at the top of the file.

Keep it current: if the feature's purpose changes, update the header in the same commit.

---

## 3. Docstrings on every function

**Every function gets a docstring** — what it does, its parameters, what it returns, and
any side effects or failure modes. No silent, undocumented functions.

- **Python** — `"""…"""` describing params and return; note raised exceptions and any
  I/O or data mutation.
- **Kotlin / Java** — KDoc/Javadoc with `@param` / `@return` (and `@throws` where it
  matters).
- **TypeScript** — TSDoc (`/** … */`); let types carry the shapes, prose carries the
  intent and edge cases.

Trivial one-liners still get a one-sentence docstring. Public/entry-point functions
(endpoints, ViewModel actions, exported utilities) get the fullest treatment.

---

## 4. A `Design.md` per app

**Maintain a `Design.md` at the root of each app/service**, documenting all of its
features. It is the human-readable map of what the app does and how its pieces fit:

```
apps/android/Design.md
apps/dashboard/Design.md
services/ai-service/Design.md
services/road-intelligence-service/Design.md
```

Each `Design.md`:

- Lists **every feature** with a one-paragraph description and the files that implement it.
- Describes the **main flows** (e.g. request → score → explain → speak).
- Notes **config**, **data**, and any **contract** the app depends on.
- Is **updated in the same change** that adds or alters a feature.

This is the app-scoped complement to the repo-wide living design doc
[`08-detailed-design.md`](08-detailed-design.md) — keep both in sync; `Design.md` is the
"what this app does" view, `08-detailed-design.md` is the cross-service design log.

---

## 5. Logging

Log enough that a run can be understood from its logs alone.

### 5a. Function calls → `info`
Log every function call at **`info`** level, including its **parameters**. Use each
platform's structured logger — never `print` / `println` / `console.log` in committed
code:

- **Python** — `logging.getLogger(__name__)`; `log.info("predict(cell=%s, ctx=%s)", …)`.
- **Kotlin / Java** — the platform logger (`Log`/`Timber` on Android, SLF4J on Spring).
- **TypeScript** — a small shared logger wrapper, not raw `console`.

Keep parameter logging sensible: log identifiers, sizes, and enums; don't dump large
payloads or secrets.

### 5b. GenAI calls → log **everything** (except inline data)
For **every generative-AI call**, log the full call and its result:

- **Request**: model name/id, the **full prompt**, and the **config** (temperature,
  max tokens, system instruction, tools, safety settings, etc.).
- **Response**: the model's output text / structured result.
- **Strip inline data** — do **not** log embedded images, audio, base64 blobs, or file
  bytes; log a placeholder + size/metadata instead (`<inline image: 128KB, png>`).

This applies to **both** GenAI surfaces in the repo:
- **On-device Gemma** in Android (`ai/GemmaExplainer.kt`) — log model id, the explain
  prompt, generation config, and the returned explanation.
- **Server-side Gemini** in Python (`training/…`, `app/news_extract.py`) — log model,
  prompt, config, and output for news extraction and any other Gemini use.

Never log API keys or credentials.

---

## 6. Centralize configurable items

**Group all configurable items in one place per app** — model names, endpoints, ports,
thresholds, feature flags, prompt templates, band cutoffs. No magic strings/numbers
scattered across files; no hardcoded URLs or model ids inline.

- **Python** — a single `config.py` (constants + `os.environ` reads with safe defaults).
  Model ids, file paths, risk-band cutoffs, and Gemini model names live here.
- **Spring** — `application.yml` + typed `@ConfigurationProperties`; keep the existing
  `config/` package as the home for config beans.
- **Android** — a central `Config`/`Constants` object (backend base URL already comes
  from `local.properties` / `BuildConfig` — keep that pattern; don't inline URLs).
- **Dashboard** — a single config/env module; read the API base URL from Vite env, not a
  literal.

This dovetails with the env-var rule in `engineering-principles.md`: **config from env,
sane defaults, nothing hardcoded, nothing secret committed.** The centralized file is
where those env reads and defaults are declared once.

---

## 7. Always provide a safe way to test scripts

**Any script must be runnable without altering real data.** Building/testing a script
must never mutate the seed DB, the committed datasets, or production-ish state as a side
effect.

- Support a **dry-run** flag (`--dry-run`) and/or an explicit **output path** so a run
  can write to a scratch/temp location instead of the canonical file.
- Read/write paths come from **config or CLI args**, never hardcoded to the real dataset.
- Destructive or regeneration steps (reseed, precompute overwrite, DB drop) must be
  **explicit and opt-in** — never the default of a plain invocation.
- Provide a small **sample/fixture** or a `--sample N` mode so the script can be
  exercised quickly without the full dataset.
- Prefer **pure functions** for the transform logic so it can be unit-tested without I/O.

Example shape for the Python training/precompute scripts:

```
python -m training.precompute --dry-run          # compute, print summary, write nothing
python -m training.precompute --out /tmp/out.csv  # write to scratch, not db/seed/
python -m training.precompute                     # writes canonical output (explicit)
```

---

## Checklist (before you commit)

- [ ] New feature → its **own file(s)**, single responsibility.
- [ ] Each touched file has an up-to-date **header comment** (what / why / use cases).
- [ ] Every function you added/changed has a **docstring**.
- [ ] The app's **`Design.md`** is updated for any feature change.
- [ ] Function calls log at **`info`** with params; **GenAI calls log model + prompt +
      config + output** (inline data stripped); no `print`/`console.log`; no secrets.
- [ ] New configurable values live in the **central config**, read from env with defaults.
- [ ] Any script you added/changed has a **dry-run / scratch-output** path and doesn't
      mutate real data by default.

Then run the full pre-push gate in
[`engineering-principles.md` §"Before you push"](engineering-principles.md) /
`/pre-push-review`.
