# Ophanim Agent Instructions

Before editing source code, read the project skill that matches the work:

- `.agents/skills/ophanim-source-architecture/SKILL.md` for repo layout, Maven modules, style, build commands, and general edit workflow.
- `.agents/skills/ophanim-weaving-instrumentation/SKILL.md` for ASM, ByteBuddy, runtime attachment, patch annotations, transform safety, and recognizers.
- `.agents/skills/ophanim-telemetry-runtime/SKILL.md` for semantic telemetry attributes, recorders, the metric registry and buffers, scheduler usage, logging, and hot-path telemetry constraints.
- `.agents/skills/ophanim-platform-bindings/SKILL.md` for Bukkit, Velocity, platform lifecycle, platform providers, dispatchers, plugin metadata, and platform patch registries.
- `.agents/skills/ophanim-contribution-workflow/SKILL.md` for validation, review, branch, commit, and PR expectations.

`AGENTS.md` is the sole top-level agent instruction file in this repository. Record all new agent instructions, architecture constraints, and operational notes in `AGENTS.md` (or canonical skills under `.agents/skills`); do not create or reintroduce `CLAUDE.md`, `GEMINI.md`, or other tool-specific root instruction files.

The canonical skills live under `.agents/skills`. Workspace rules live under `.agents/rules` (such as `.agents/rules/ophanim-core.md`) and should point agents back to `AGENTS.md` and these skills.

Treat source code as the authority. The skills are distilled operational guidance, not replacements for reading nearby implementation.

Legacy `probeId` guidance may appear only in migration notes or historical references; it is deprecated and is not the canonical telemetry identity model.

## Rewrite v2

- The v2 rewrite (decision D18) is the sanctioned lifecycle redesign for rule 6 below: no agent attach at boot, lifecycle driven directly by `PlatformLifecycleInvoker`, dynamic attach only for opt-in Deep Mode (off in v1).
- Planning docs live locally under `docs/` (gitignored): `docs/REWRITE_PLAN.md` (authoritative), `docs/phases/PHASE*.md` (per-phase specs). While a rewrite phase is in progress, the plan overrides the skills where they conflict; update the skills as each phase lands.
- Transitional classes (`TypeBasedRecorder`, `StatisticsWindow`, `OphanimWeaveBootstrap`) are legacy and are replaced in the phase the plan names; do not extend them.
- Invariants:
  - Java 21 only (`--release 21`); no Java 22+ APIs.
  - Values stored in a `ClassValue` must be JDK types (no plugin-classloader types).
  - No `synchronized` around blocking work (virtual threads would pin).
  - `ThreadLocal` is banned on hot paths.
  - Paper-only types are used only behind capability checks.

## Branch Policy

- `dev` is the default branch for active development. Base all work on `dev`, target pull requests at `dev`, and push work-in-progress there or to topic branches cut from `dev`.
- `master` holds verified builds only. It changes only by promoting `dev` after verification. Never commit directly to `master` or push unverified work to it.
- Verification before promoting `dev` to `master`:
  - `mvn test` passes across the reactor.
  - `mvn -pl bukkit -am package` and `mvn -pl velocity -am package` succeed.
  - A live smoke run passes: the plugin enables and disables cleanly on the reference Paper server without JVM attach flags.
- Do not rewrite history that has already been pushed unless the user asks.
- This policy overrides any branch guidance in `.agents/skills`.

For every source edit:

1. Read the relevant skill before planning or changing code.
2. Inspect nearby existing code and preserve module ownership, naming, lifecycle, and performance assumptions.
3. Keep changes scoped to the requested behavior.
4. Keep main-thread and instrumentation hot paths allocation-free, blocking-free, logging-free, reflection-free, serialization-free, scheduler-free, and fixed-arity.
5. Prefer existing Ophanim abstractions such as `TaskDispatcher`, `ResilientScheduler`, `MutableReference`, `PatchRegistry`, and `OphanimBridge`.
6. Lifecycle redesign is governed by the Rewrite v2 plan: do not reintroduce boot-time agent attach, and do not add lifecycle paths outside `PlatformLifecycleInvoker` unless the plan or task requires it.
7. Run the smallest validation that meaningfully covers the change, and mention validation that could not be run.
