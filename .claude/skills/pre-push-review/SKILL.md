---
name: pre-push-review
description: Pre-push / pre-PR quality gate for SafePath AI — self-review the diff, run whatever tests/build exist (minimal setup), verify the API contract is in sync, update the plan, then push the feature branch and open a PR. Use before every push or pull request.
---

# Pre-push / pre-PR review

Run this before pushing a `feature/<phase>` branch or opening a PR. Tests are minimal early
on — run what exists; never skip the self-review or the build check.

## 1. Self-review the diff
- `git diff main...HEAD` — read every change end to end.
- Remove debug prints, dead/commented code, accidental files, and stray TODOs.
- No secrets / API keys / `.env` in the diff (`git diff --staged --name-only`).
- Each change is in the correct layer (no ML in Java, no business logic in apps,
  controllers thin, etc.).

## 2. Run tests / build (minimal setup) for what you touched
- **ai-service**: `cd services/ai-service && (pytest -q || python -m py_compile app/*.py)`
- **backend**: `cd services/road-intelligence-service && ./mvnw -q test` (or `./mvnw -q compile`)
- **dashboard**: `cd apps/dashboard && npm run build` (+ `npm test` if present)
- **android**: `cd apps/android && ./gradlew testDebugUnitTest` (or `assembleDebug`)
- **infra touched**: `docker compose config` (and `docker compose up` if feasible)

The build MUST succeed. If a toolchain isn't installed, say so in the PR instead of skipping
silently.

## 3. Contract in sync
If you changed any API, complete the `/update-api-contract` checklist (docs, OpenAPI,
backend DTOs, Postman, consumers).

## 4. Update the plan + design doc
Tick the relevant `.claude/plan/phase-*.md` checkboxes, and append a dated Design Log entry
(+ refresh the DB diagram/flows) in `.claude/docs/08-detailed-design.md`.

## 5. Branch nomenclature + push + open PR
**Branch naming — always prefixed, one branch per phase/topic, never commit to `main`:**
- `feature/<phase-or-topic>` — new work (e.g. `feature/phase-0-foundation`, `feature/risk-heatmap`)
- `fix/<slug>` — bug fixes · `chore/<slug>` — tooling/docs. Default is `feature/`.

**Push:** `git push -u origin feature/<phase-or-topic>`

**Open the PR** with the GitHub CLI (`gh`):
```bash
gh pr create --base main --head feature/<phase-or-topic> \
  --title "<phase/topic>: <concise summary>" \
  --body "$(cat <<'EOF'
## What
<what changed>

## Why
<why / which phase — link .claude/plan/phase-N-*.md>

## How verified
<tests/build you ran + results; note any toolchain not installed>

Generated with [Claude Code](https://claude.com/claude-code)
EOF
)"
```
Keep the PR scoped to one phase and link its plan file. Print the PR URL when done.

See `engineering-principles.md → Before you push / raise a PR`.
