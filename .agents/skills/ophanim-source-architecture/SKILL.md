---
name: ophanim-source-architecture
description: Repo-local Ophanim development guidance for source edits, Maven modules, package ownership, Java 21 style, build and validation commands, and preserving the diagnostic toolkit architecture. Use before any Codex, Claude Code, Antigravity, or other agent edits to Java, Maven, resources, tests, layout, or general source structure in this repository.
---

# Ophanim Source Architecture

## Pre-edit workflow

Read this skill before source edits. Then inspect the relevant `pom.xml` files and nearby code before planning or changing files.

Use these anchors when needed:

- Root `pom.xml` for Java 21, dependency versions, modules, repositories, and shared plugin management.
- `common/pom.xml` for runtime, ASM, ByteBuddy, OSHI, Guava, JOL, and smoke test wiring.
- `bukkit/pom.xml` and `bukkit/src/main/resources/plugin.yml` for Bukkit packaging and metadata.
- `velocity/pom.xml` for Velocity annotation processing and shaded runtime dependencies.

Do not edit `target/` or generated build output. Preserve the current multi-module layout unless the user explicitly asks for a structural change.

## Architecture map

Ophanim is a Java 21 Maven reactor with three modules:

- `common`: shared bootstrap, lifecycle, platform abstractions, schedulers, logging, monitoring, telemetry math, bytecode patch metadata, target resolution, transform engine, runtime bridge, and verification.
- `bukkit`: Bukkit/Paper binder, plugin metadata, Bukkit task dispatcher, platform provider, dynamic weaving bootstrap, Bukkit recognizer, Bukkit patch classes, and fallback entrypoint.
- `velocity`: Velocity binder, Velocity task dispatcher, platform provider, and Velocity weaving bootstrap. It currently enables an empty patch registry.

Use these package boundaries:

- `me.stella.common.bootstrap`: global loader, dynamic attach guard, dispatcher lookup.
- `me.stella.common.bootstrap.lifecycle`: ByteBuddy lifecycle advice and reflective fallback invoker.
- `me.stella.common.injectors.annotations`: platform lifecycle and dispatcher annotations.
- `me.stella.common.injectors.weave.annotation`: patch DSL annotations and enum values.
- `me.stella.common.injectors.weave.model`: immutable patch definitions, selectors, captures, registry, and validation result models.
- `me.stella.common.injectors.weave.resolve`: exact and smart target matching over loaded classes and ASM class nodes.
- `me.stella.common.injectors.weave.match`: statement selectors for invocation, declaration, and opcode matches.
- `me.stella.common.injectors.weave.transform`: ASM transform engine, class fork transformer, function injection transformer, class writer, markers, diagnostics, and failures.
- `me.stella.common.injectors.weave.runtime`: runtime flags, semantic telemetry bridge, legacy probe registry, and transformed-class registry.
- `me.stella.common.monitors`: semantic telemetry attributes/metadata, recorder lookup, ring-buffer recorder, and monitor domains.
- `me.stella.common.scheduler`: `TaskDispatcher`, `ExecutionThreadType`, `ResilientScheduler`, and task handles.
- `me.stella.common.utility`: small reference/record helpers.
- `me.stella.bukkit` and `me.stella.velocity`: platform entrypoints plus platform-local injectors, dispatchers, and providers.

When adding behavior, place it where the existing ownership model already expects it. Do not move responsibilities across bootstrap, platform binders, weave metadata, transform logic, runtime bridge, recorder aggregation, or dispatchers as part of unrelated work.

## Style

Follow the surrounding file. For new Java and XML, use the repository's dominant 4-space indentation. Do not run broad formatters across existing files.

Prefer Java 21 features already present in the project, including virtual threads, records, switch arrows, and `CompletableFuture.failedFuture`.

Keep these local conventions:

- Match nearby import ordering, visibility, finality, null handling, and comments.
- Use `MutableReference<T>` for global lifecycle references when a manager-style singleton already follows that pattern.
- Use `TaskDispatcher` for platform-aware sync handoff and `ResilientScheduler` for async, virtual, delayed, and repeating work.
- Keep comments sparse and useful, especially around ASM stack/local manipulation or concurrency invariants.
- Avoid empty catch blocks. If an exception is intentionally ignored, leave a short reason or preserve an existing local pattern only when changing unrelated behavior would add risk.
- Do not casually normalize dependency versions. `common/pom.xml` currently pins ByteBuddy artifacts explicitly even though the parent also defines a version.

## Build and validation

Use Maven from the repository root.

- `mvn test` runs reactor tests and the common smoke tests.
- `mvn -pl common test` validates common-only changes.
- `mvn -pl bukkit -am package` validates Bukkit packaging with common.
- `mvn -pl velocity -am package` validates Velocity packaging with common and annotation processing.
- `mvn -DskipTests package` is useful for packaging-only checks when tests are unrelated.
- `mvn verify` also triggers configured resource-copy behavior for final jars.

For documentation-only, rule-only, or skill-only changes, prefer `git diff --check` and skill frontmatter validation. Do not run Maven unless source or build files changed.

If validation depends on unavailable local repositories, platform APIs, Java 21, or dynamic attach flags, report the exact blocker instead of replacing it with an unrelated check.
