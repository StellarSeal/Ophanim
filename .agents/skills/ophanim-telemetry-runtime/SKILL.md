---
name: ophanim-telemetry-runtime
description: Ophanim guidance for telemetry runtime, semantic string attributes, MonitorType domains, AbstractRecorder, TypeBasedRecorder, ring buffers, semantic metadata snapshots, MonitorMath, TaskDispatcher, ResilientScheduler, logging, and hot-path data flow. Use before editing common monitors, runtime bridge code, scheduler code, logging, metrics, or telemetry aggregation.
---

# Ophanim Telemetry Runtime

## Required reading

Read this skill before editing runtime telemetry, recorders, semantic identity, scheduler behavior, logging, or telemetry math.

Important anchors:

- `common/src/main/java/me/stella/common/injectors/weave/runtime/OphanimBridge.java`
- `common/src/main/java/me/stella/common/injectors/weave/runtime/OphanimProbeRegistry.java` only for legacy migration context
- `common/src/main/java/me/stella/common/monitors/AbstractRecorder.java`
- `common/src/main/java/me/stella/common/monitors/TypeBasedRecorder.java`
- `common/src/main/java/me/stella/common/monitors/ProbeMetadata.java` only when migrating legacy metadata models
- `common/src/main/java/me/stella/common/scheduler/TaskDispatcher.java`
- `common/src/main/java/me/stella/common/scheduler/ResilientScheduler.java`
- `common/src/main/java/me/stella/common/math/MonitorMath.java`

## Runtime data model

The canonical telemetry identity model is semantic string attributes, not runtime probe IDs.

`probeId`, `ophanim$probeId`, `ProbeIdRegistry`, and `OphanimProbeRegistry.assignProbeId(...)` are legacy/deprecated mechanisms. Do not use them to determine listener, event, handler, executor, packet, command, scheduler, or operation identity in new recorder or instrumentation work.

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

The recommended hot queue shape is parallel arrays:

```text
String[] eventQueue
String[] handlerQueue
String[] executorQueue
String[] pluginQueue
long[] durationQueue
AtomicIntegerArray frameStates
AtomicLong writeTail
AtomicLong readHead
```

Add only the semantic string columns required by the `MonitorType`. Keep queue writes fixed-layout and avoid object payloads, boxed frames, maps, lists, arrays, varargs, serialization buffers, or diagnostic envelopes on the hot path.

`OphanimBridge.emit(...)` routes timing data to `AbstractRecorder.peekRecorder(...)`. Preserve static, fixed-arity bridge methods so injected code can call them with `INVOKESTATIC`. List/Map attribute APIs may exist only for non-hot manual, fallback, diagnostic, or async paths unless the collections are immutable/preallocated and reused.

## Recorders and aggregation

`AbstractRecorder` owns recorder lookup and semantic metadata/snapshot registries per `MonitorType`. It lazily initializes concrete recorders off the main path using `TaskDispatcher.SELF` and returns no-op fallback recorders while initialization is pending.

`TypeBasedRecorder` owns semantic-attribute MPSC-style ring buffers:

- `String[] eventQueue`
- `String[] handlerQueue`
- `String[] executorQueue`
- `String[] pluginQueue`
- `long[] durationQueue`
- `AtomicIntegerArray frameStates`
- `AtomicLong writeTail`
- `AtomicLong readHead`

When the queue is full, telemetry is dropped to protect the main thread. Preserve that behavior unless the user explicitly asks for lossless telemetry and accepts the performance tradeoff.

The drain loop runs on a virtual thread and ingests samples into semantic-keyed `StatisticsWindow` instances. Keep aggregation, visualization, snapshot building, logging, and network output off the main path.

`ProbeMetadata` is legacy naming. Prefer semantic metadata or snapshot models for asynchronous inspector, logging, or socket consumers. Register or bind metadata once during setup or off-thread; never derive class names on every event dispatch.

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

- `OphanimLoader.SYSTEM`
- `OphanimLoader.PLATFORM`
- `OphanimLoader.LOGGER`
- `TaskDispatcher.SELF`
- `OphanimWeaveBootstrap.SELF`

When adding a global service with similar lifecycle semantics, follow the existing `MutableReference.empty()`, `provide(...)`, `set(...)`, `cleanupAndClear(...)`, and `clear()` pattern. Do not introduce a second singleton style in unrelated code.

## Math and logging

Use `MonitorMath` for mean, standard deviation, z-score, outlier checks, and packet-size estimates. Keep in mind that `TypeBasedRecorder.StatisticsWindow.asCollection()` boxes values for `MonitorMath`; do not call it from instrumentation hot paths.

Use `OphanimLogger` or the platform logger outside hot paths. Never log from injected measurement wrappers or recorder `record(...)` methods.

## Legacy migration notes

Treat `probeId`, `ophanim$probeId`, `ProbeIdRegistry`, `OphanimProbeRegistry.assignProbeId(...)`, and primitive probe queues as deprecated migration context only. When touching old code, migrate toward stable semantic string attributes without moving allocation, reflection, lookup, logging, serialization, file I/O, or scheduler work into injected wrappers or recorder `record(...)` hot paths.
