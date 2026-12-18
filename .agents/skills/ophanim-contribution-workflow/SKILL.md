---
name: ophanim-contribution-workflow
description: Ophanim contribution workflow guidance for scoped changes, self-review, validation selection, branch and commit caution, PR text, testing methodology, and documentation-only changes. Use before preparing branches, commits, pull requests, review responses, or contribution-facing documentation in this repository.
---

# Ophanim Contribution Workflow

## Contribution posture

Keep changes small and reviewable. This repository contains bytecode transforms and server hot paths, so broad rewrites, style-only churn, and architecture pivots carry more risk than they appear to.

Before presenting work for review:

- Self-review the diff.
- Name affected modules and runtime paths.
- Explain validation that was run.
- Call out unvalidated dynamic instrumentation behavior.
- Mention if a change affects main-thread, injected, or recorder hot paths.
- Avoid unrelated dependency, formatting, or package moves.

## Branches and commits

Follow the Branch Policy in `AGENTS.md`: `dev` is active development, `master` holds verified builds only. Commit messages use `type: message` (for example `feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `build:`). During a rewrite phase, executors do not commit or push unless told; the orchestrator makes atomic commits.

Do not rewrite history, reset, or discard unowned changes unless the user explicitly asks.

## PR text

When preparing PR text, include:

- What changed.
- Why the change is needed.
- Affected modules and hot paths.
- Validation commands and results.
- Any fallback behavior or Deep Mode (dynamic attach) limitations.
- Any remaining risks or follow-up tests.

For ASM or instrumentation changes, describe target selection, stack/local safety, failure behavior, and fallback behavior.

For telemetry changes, describe whether the main-thread or injected hot path still avoids allocation, blocking, logging, reflection, and semantic reconstruction.

## Validation expectations

Choose validation by risk:

- Skill, rule, or documentation-only change: run skill/frontmatter checks when available and `git diff --check`.
- Narrow common Java change: run `mvn -pl common test`.
- Bukkit-only change: run `mvn -pl bukkit -am package`.
- Velocity-only change: run `mvn -pl velocity -am package`.
- Cross-module runtime or weaving change: run `mvn test` or a broader Maven build that covers affected modules.
- High-risk Deep Mode, dynamic attach, or ASM behavior: add or run targeted runtime/smoke validation when feasible, and clearly report what could not be exercised locally.

If validation cannot run because of missing repositories, platform jars, Java 21, or JVM flags, report the exact blocker.
