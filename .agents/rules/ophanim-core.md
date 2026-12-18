# Ophanim Core Agent Rule

Use this as the workspace-level Ophanim rule for Antigravity and other rule-aware agents.

Before source edits, read @../../AGENTS.md and load the relevant canonical skill:

- @../skills/ophanim-source-architecture/SKILL.md for layout, style, Maven, and validation.
- @../skills/ophanim-weaving-instrumentation/SKILL.md for bytecode transforms, patch annotations, class forks, function injections, and recognizers.
- @../skills/ophanim-telemetry-runtime/SKILL.md for semantic telemetry attributes, recorders, ring buffers, schedulers, and telemetry hot paths.
- @../skills/ophanim-platform-bindings/SKILL.md for Bukkit, Velocity, lifecycle fallback, platform providers, dispatchers, and platform registries.
- @../skills/ophanim-contribution-workflow/SKILL.md for review, branch, PR, and testing expectations.

Keep source edits conservative:

- Preserve Java 21, Maven module boundaries, and existing package ownership.
- Keep instrumentation and recorder hot paths allocation-free, blocking-free, logging-free, reflection-free, serialization-free, scheduler-free, and fixed-arity.
- Use `TaskDispatcher` and `ResilientScheduler` for async, virtual, delayed, and sync handoff work.
- Preserve `MutableReference` singleton-style lifecycle where it is already used.
- Preserve dynamic attach fallback behavior for Bukkit and Velocity.
- Do not introduce or preserve `probeId` as the active runtime identity model.
- Record new agent notes and top-level instructions in `AGENTS.md` only; do not create `CLAUDE.md` or `GEMINI.md`.
- Run the smallest meaningful validation after changes.
