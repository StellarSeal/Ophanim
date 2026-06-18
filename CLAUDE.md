# Ophanim Claude Instructions

Before editing source code, read the Claude skill entrypoint that matches the work:

- `.claude/skills/ophanim-source-architecture/SKILL.md` for repo layout, Maven modules, style, build commands, and general edit workflow.
- `.claude/skills/ophanim-weaving-instrumentation/SKILL.md` for ASM, ByteBuddy, patch annotations, transform safety, and recognizers.
- `.claude/skills/ophanim-telemetry-runtime/SKILL.md` for semantic telemetry attributes, recorders, ring buffers, scheduler usage, logging, and hot-path telemetry constraints.
- `.claude/skills/ophanim-platform-bindings/SKILL.md` for Bukkit, Velocity, lifecycle fallback, platform providers, dispatchers, plugin metadata, and platform patch registries.
- `.claude/skills/ophanim-contribution-workflow/SKILL.md` for validation, review, branch, commit, and PR expectations.

The Claude skills are native entrypoints that delegate to canonical `.agents/skills` content. Follow that canonical guidance before planning or changing source code.

For every source edit, inspect nearby code first, preserve Ophanim's architecture and hot-path constraints, keep changes scoped, and run the smallest useful validation.
