# Ophanim

<div align="center">

**Ophanim** is a Java 21 diagnostic and instrumentation toolkit for Minecraft server platforms, focused on runtime bytecode weaving, semantic telemetry, and low-overhead performance diagnostics for Bukkit/Paper and Velocity deployments.

<br>

![Java 21](https://img.shields.io/badge/Java-21-2f6fdd?style=for-the-badge)
![Maven](https://img.shields.io/badge/Build-Maven-cb3837?style=for-the-badge)
![Platforms](https://img.shields.io/badge/Platforms-Bukkit%20%7C%20Velocity-4f8f38?style=for-the-badge)
![Version](https://img.shields.io/badge/Ophanim-2026.05-8a63d2?style=for-the-badge)

</div>

> [!WARNING]
> Ophanim installs runtime instrumentation through ByteBuddy and ASM. Full weaving requires Java 21 and JVM attach flags such as `-Djdk.attach.allowAttachSelf=true` and `-XX:+EnableDynamicAgentLoading`. Without dynamic attachment, platform lifecycle fallback paths are used and some telemetry may be unavailable or lower precision.

## Overview

Ophanim is structured as a multi-module diagnostics platform rather than a single server plugin. Shared bootstrap, schedulers, telemetry recorders, bytecode patch metadata, transform logic, and diagnostic services live in `common`. Platform binders live in `bukkit` and `velocity`, where they connect server lifecycle events, dispatchers, platform providers, and patch registries to the shared runtime.

The runtime starts from the platform entrypoint, installs lifecycle bootstrap handling, publishes the active platform and task dispatcher through `OphanimLoader`, then enables `OphanimWeaveBootstrap` with the platform's patch registry and target recognizers.

## Architecture At A Glance

```mermaid
flowchart LR
    subgraph Common["common"]
        Loader["OphanimLoader"]
        Scheduler["TaskDispatcher + ResilientScheduler"]
        Weave["Patch model, resolver, verifier, ASM transforms"]
        Runtime["OphanimBridge + recorder registry"]
        Diagnostics["Statistical diagnostics + session logs"]
    end

    subgraph Bukkit["bukkit"]
        BukkitEntry["OphanimBukkit"]
        BukkitDispatcher["BukkitTaskDispatcher"]
        BukkitPatches["Bukkit event listener patches"]
        BukkitRecognizer["Plugin manager recognizer"]
    end

    subgraph Velocity["velocity"]
        VelocityEntry["OphanimVelocity"]
        VelocityDispatcher["VelocityTaskDispatcher"]
        VelocityRuntime["Shared runtime bootstrap"]
    end

    Bukkit --> Common
    Velocity --> Common
    BukkitPatches --> Weave
    BukkitRecognizer --> Weave
    Weave --> Runtime
    Runtime --> Diagnostics
```

| Module | Role | Source footprint |
| --- | --- | ---: |
| `common` | Shared bootstrap, lifecycle advice, platform abstractions, schedulers, logging, telemetry, diagnostics, patch metadata, resolvers, verifiers, and transform engine | 102 main Java files |
| `bukkit` | Bukkit/Paper plugin entrypoint, task dispatcher, provider, dynamic weaving bootstrap, event/listener patches, recognizer, and fallback path | 10 main Java files |
| `velocity` | Velocity plugin entrypoint, task dispatcher, provider, and shared weaving bootstrap | 4 main Java files |

## Runtime Bootstrap

```mermaid
sequenceDiagram
    participant Platform as Bukkit/Velocity
    participant Entry as Platform entrypoint
    participant Lifecycle as PlatformLifecycleBootstrap
    participant Loader as OphanimLoader
    participant Weave as OphanimWeaveBootstrap
    participant Diagnostics as Diagnostics/logging services

    Platform->>Entry: enable or initialize
    Entry->>Lifecycle: install lifecycle advice
    Lifecycle->>Loader: invoke @PlatformInitialize
    Loader->>Loader: publish platform, logger, SystemInfo, TaskDispatcher
    Entry->>Weave: enable patch registry
    Weave->>Weave: validate patches
    Weave->>Weave: install ByteBuddy transformer
    Weave->>Platform: retransform loaded targets when supported
    Weave->>Diagnostics: start session logs and statistical snapshots
```

| Stage | Implementation detail |
| ---: | --- |
| 1 | Platform entrypoint loads `PlatformLifecycleBootstrap` from a static initializer |
| 2 | Lifecycle advice invokes methods annotated with `@PlatformInitialize` and `@PlatformShutdown` when dynamic attach is available |
| 3 | Fallback lifecycle invocation calls platform methods directly when dynamic lifecycle instrumentation is unavailable |
| 4 | `OphanimLoader` creates the platform descriptor, shared logger, OSHI `SystemInfo`, and platform-specific `TaskDispatcher` |
| 5 | `OphanimWeaveBootstrap` validates the patch registry, initializes `OphanimBridge`, installs the transformer, and retransforms loaded classes when possible |
| 6 | Session logging and statistical diagnostics start after weaving is enabled |

## Instrumentation Surface

| Area | What Ophanim provides |
| --- | --- |
| Patch DSL | `@OphanimPatch`, `@Target`, `@InjectFunction`, `@At`, capture annotations, and patch mode metadata |
| Target resolution | Exact class/method resolution plus smart recognizers for platform-specific loaded classes |
| Bytecode transforms | ASM-backed function injection, class fork transforms, local allocation helpers, marker methods, and transform diagnostics |
| Validation | Patch validation, hot-path safety checks, bytecode verification, warnings, and hard failures before installation |
| Runtime bridge | `OphanimBridge` exposes fixed-arity hot-path methods for listener timing and recording state |
| Bukkit event monitoring | Bukkit currently registers listener/event timing patches for plugin manager and registered listener execution paths |
| Velocity runtime | Velocity currently boots the shared runtime with an empty patch registry, leaving room for future Velocity-specific instrumentation |
| Fallback behavior | Bukkit installs a lower-precision event monitor fallback when weaving cannot be enabled |

## Telemetry Model

Ophanim's current canonical telemetry path uses semantic string attributes rather than legacy numeric probe IDs. The legacy `probeId` APIs still exist for migration compatibility, but new telemetry should flow through semantic keys.

| Component | Role |
| --- | --- |
| `MonitorType` | Domain enum for listeners, events, ticks, CPU, and packets |
| `SemanticMetricKey` | Aggregation key for monitor type plus stable semantic attributes |
| `OphanimBridge.emitListenerTiming(...)` | Allocation-free hot-path listener timing emission |
| `TypeBasedRecorder` | Primitive MPSC ring buffer that accepts stable string references and duration values |
| `StatisticsWindow` | Bounded sample window used by asynchronous aggregation |
| `StatisticalDiagnosticService` | Computes count, min, max, mean, p95, spike count, last spike, and dropped frame metrics |
| `SessionLogManager` | Creates per-session JSON Lines outputs under `ophanim-logs/sessions/<session-id>/` |

For listener timing, the semantic key maps fields as follows:

| Attribute | Meaning |
| --- | --- |
| `primary` | Event class name |
| `secondary` | Listener or handler class name |
| `tertiary` | Executor class name |
| `quaternary` | Plugin name |

## Diagnostics And Logs

Ophanim starts diagnostics after successful weaving bootstrap.

| Output | Purpose |
| --- | --- |
| `ophanim-logs/sessions/<session-id>/metadata.jsonl` | Session start/end metadata, platform, and version |
| `ophanim-logs/sessions/<session-id>/telemetry.jsonl` | Structured telemetry frames when emitted through the session logger |
| `ophanim-logs/sessions/<session-id>/diagnostics.jsonl` | Statistical diagnostic snapshots |

Default diagnostic settings currently compute snapshots every `5000` milliseconds and flag spikes at both `2.0x` mean and `3.0` standard deviations.

## Platform Binders

| Platform | Entrypoint | Dispatcher | Packaging notes |
| --- | --- | --- | --- |
| Bukkit/Paper | `me.stella.bukkit.OphanimBukkit` | `BukkitTaskDispatcher` | Builds `Ophanim-Bukkit.jar`; plugin metadata lives in `bukkit/src/main/resources/plugin.yml` |
| Velocity | `me.stella.velocity.OphanimVelocity` | `VelocityTaskDispatcher` | Builds `Ophanim-Velocity.jar`; plugin metadata is generated from the Velocity `@Plugin` annotation |

The Bukkit binder targets startup loading and declares Netty as a Bukkit library. ProtocolLib and spark are provided-scope integration dependencies. The Velocity binder shades the shared runtime dependencies needed by the common module.

## Requirements

| Requirement | Notes |
| --- | --- |
| Java | 21+ |
| Build tool | Maven 3.9+ recommended |
| Bukkit API | Spigot API `1.21.4-R0.1-SNAPSHOT` |
| Velocity API | Velocity API `3.5.0-SNAPSHOT` |
| Runtime instrumentation | `-Djdk.attach.allowAttachSelf=true` and `-XX:+EnableDynamicAgentLoading` for full dynamic attach support |
| Optional platform integrations | ProtocolLib `5.1.0` and spark API `0.1-SNAPSHOT` are declared as provided dependencies for Bukkit |

## Build

```bash
mvn -DskipTests package
```

Focused module checks:

```bash
mvn -pl common test
mvn -pl bukkit -am package
mvn -pl velocity -am package
```

Full verification, including configured jar copy behavior:

```bash
mvn verify
```

Build outputs are produced by the platform modules:

| Module | Artifact |
| --- | --- |
| `bukkit` | `bukkit/target/Ophanim-Bukkit.jar` |
| `velocity` | `velocity/target/Ophanim-Velocity.jar` |
| `verify` phase copy | `out/` receives final jars through the configured Maven resources execution |

## Install

1. Build the desired platform jar with Maven.
2. Place `Ophanim-Bukkit.jar` into a Bukkit/Paper server `plugins/` directory or `Ophanim-Velocity.jar` into a Velocity `plugins/` directory.
3. Start the server with Java 21.
4. For full runtime weaving, include `-Djdk.attach.allowAttachSelf=true` and `-XX:+EnableDynamicAgentLoading` in the JVM arguments.
5. Check startup logs for dynamic attach status, patch validation warnings, and whether fallback lifecycle paths were used.
6. Inspect `ophanim-logs/sessions/` for session metadata and diagnostic output.

## Development Notes

| Rule | Why it matters |
| --- | --- |
| Keep hot paths fixed-arity | Injected hooks should avoid allocation, reflection, logging, scheduling, serialization, and blocking work |
| Keep semantic telemetry canonical | New runtime telemetry should identify work by stable semantic attributes rather than new numeric probe IDs |
| Keep platform code thin | Bukkit and Velocity modules should bind lifecycle, dispatcher, provider, recognizer, and patch registry concerns to shared common runtime behavior |
| Keep weaving validated | Patch definitions should pass registry validation, bytecode verification, and hot-path safety checks before runtime installation |
| Keep dynamic attach fallbacks | Platform lifecycle fallback paths are required for JVMs that cannot install ByteBuddy lifecycle advice |
| Keep diagnostics off-thread | Aggregation, percentile math, spike detection, and log commits belong on asynchronous or virtual-thread paths |

## Tests

Current test coverage lives under `common/src/test/java` and covers semantic telemetry keys/frames, diagnostic settings, session logging, logger smoke behavior, and dynamic attachment guard behavior.

```bash
mvn test
```

## AI Assistance & Development Transparency

This project contains local AI-agent guidance under `.agents/skills` and documents architecture constraints in `AGENTS.md`, `CLAUDE.md`, and `GEMINI.md`.

AI assistance may be used for implementation, refactoring, documentation, and architecture exploration, but source changes are expected to follow the project-local rules: Java 21, Maven module boundaries, dynamic attach fallback preservation, platform ownership boundaries, semantic telemetry, and human review before production use.
