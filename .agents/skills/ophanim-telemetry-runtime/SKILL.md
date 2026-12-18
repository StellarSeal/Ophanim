---
name: ophanim-telemetry-runtime
description: Ophanim guidance for the telemetry runtime: MetricRegistry and slot handles, the double-buffered MetricEngine and its striped off-thread path, the tick ledger, MetricReader output, TaskDispatcher, ResilientScheduler, logging, and hot-path data flow. Use before editing common metrics, runtime bridge code, scheduler code, logging, or telemetry aggregation.
---

# Ophanim Telemetry Runtime

## Required reading

Read this skill before editing runtime telemetry, recorders, semantic identity, scheduler behavior, logging, or telemetry math.

Important anchors:

- `common/src/main/java/me/stella/common/injectors/weave/runtime/OphanimBridge.java`
- `common/src/main/java/me/stella/common/metrics/MetricEngine.java` (its class comment holds the happens-before table)
- `common/src/main/java/me/stella/common/metrics/MetricRegistry.java`
- `common/src/main/java/me/stella/common/metrics/MetricReader.java` and `MetricsService.java`
- `docs/REWRITE_PLAN.md` §4.2-4.4 (target telemetry model; local, gitignored)
- `common/src/main/java/me/stella/common/scheduler/TaskDispatcher.java`
- `common/src/main/java/me/stella/common/scheduler/ResilientScheduler.java`
- `common/src/main/java/me/stella/common/math/MonitorMath.java`

## Runtime data model

The canonical telemetry identity model is semantic string attributes, not runtime probe IDs.

`probeId` and `ophanim$probeId` are removed legacy mechanisms (the registries are deleted in Phase 0). Do not use them to determine listener, event, handler, executor, packet, command, scheduler, or operation identity in new recorder or instrumentation work.

Hot telemetry frames store stable string references plus primitive measurements. Use full string-form semantic names such as:

- event class
- handler or listener class
- executor class
- plugin name
- method owner
- method name
- method descriptor
- operation
- monitor domain

When a semantic value is statically known, inject it as an `LDC` constant. When a value is runtime-only, bind it once into a stable field during construction, registration, bootstrap, or setup. Do not recompute semantic identity during each dispatch or recorder call.

Model:

- `MetricRegistry` resolves a `ComponentId` to a `MetricSlot` once, during setup; hot code carries the slot, never names or lookups. `ComponentId` holds strings and primitives only, so it never retains a plugin classloader.
- Server-thread path: a per-slot double buffer swapped with an ack protocol. No volatile writes and no CAS.
- Other threads: striped accumulators, created once per slot. They carry no tick phase and never count towards tick time.
- The tick ledger covers tick end to tick end, split into in-tick and out-of-tick time, so packet handling before a tick starts is attributed to the tick it delays.
- Thread classification compares `Thread.currentThread()` to the captured server thread. Platforms without one (Velocity) use the striped path only.

`OphanimBridge` keeps static, fixed-arity methods so injected code can use `INVOKESTATIC`. It is a no-op sink until Deep Mode is rebuilt.

## Reading and output

- `MetricReader` is the only reader of an engine. Its calls are serialized by a lock; never call the engine's `drain*` or `release*` methods from anywhere else.
- Any change to a field shared between threads must update the happens-before table in `MetricEngine` and pass `MetricEngineStressTest` with `-Dophanim.stress.seconds=10`.
- Stop order: stop the heartbeat, `flushOnStop()` on the server thread, cancel the periodic reader, final drain and report, then close the session log.
- Nothing may record on the server thread after `flushOnStop()`.

## Hot-path rules

On listener, packet, scheduler, or other runtime measurement paths:

- Do not allocate objects.
- Do not box primitive telemetry values.
- Do not log.
- Do not block, sleep, wait, join, or call synchronous scheduler APIs.
- Do not perform reflection, class lookup, stack walking, annotation scanning, `Class#getName()`, or `Object#getClass()`.
- Do not construct strings, arrays, maps, lists, lookup keys, varargs, or telemetry wrapper objects.
- Do not serialize JSON or binary payloads, format strings, or broadcast WebSocket frames.
- Do not perform file I/O.
- Do not traverse nested maps or do per-call semantic lookups.
- Do not use volatile writes or CAS on the server-thread path.
- Do not use `ThreadLocal`.
- Do not classify threads with `isPrimaryThread()`; compare against the captured server thread.

If a feature needs richer data, bind stable semantic strings before the hot path, emit fixed-arity string references and primitives, then aggregate or reconstruct snapshots asynchronously.

Binary logging may use per-session string dictionaries as an encoding detail, but those dictionaries are not runtime probe IDs and are not the recorder identity model.

## Scheduler rules

Use `TaskDispatcher.SELF.get()` when code needs platform-aware handoff.

Use `ExecutionThreadType` consistently:

- `SYNC`: platform scheduler handoff through Bukkit or Velocity dispatchers.
- `ASYNC`: fixed daemon thread pool work.
- `VIRTUAL`: Java 21 virtual-thread work, preferred for I/O, telemetry consumers, and background streams.

Use `ResilientScheduler` for delayed and repeated work. Store `TaskHandle<T>` when tasks must be cancelled during shutdown.

Do not instantiate platform scheduler tasks directly in common code. Common code should depend on `TaskDispatcher`, not Bukkit or Velocity APIs.

## Mutable references and lifecycle

Ophanim uses `MutableReference<T>` for global lifecycle references:

- `OphanimRuntime.SELF`
- `OphanimLoader.PLATFORM`
- `OphanimLoader.LOGGER`
- `TaskDispatcher.SELF`
- `OphanimWeaveBootstrap.SELF` (transitional; reworked in Phase 3 when Deep Mode is rebuilt)

When adding a global service with similar lifecycle semantics, follow the existing `MutableReference.empty()`, `provide(...)`, `set(...)`, `cleanupAndClear(...)`, and `clear()` pattern. Do not introduce a second singleton style in unrelated code.

## Math and logging

Use `MonitorMath` for mean, standard deviation, z-score, outlier checks, and packet-size estimates.

Use `OphanimLogger` or the platform logger outside hot paths. Never log from injected measurement wrappers or recorder `record(...)` methods.

## Legacy migration notes

`probeId`, `ophanim$probeId`, and primitive probe queues are deprecated; the probe registries and `record(int,long)` paths are removed in Phase 0. When touching old code, migrate toward semantic attributes and slot handles without moving allocation, reflection, lookup, logging, serialization, file I/O, or scheduler work into hot paths.
