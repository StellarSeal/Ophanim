# Copilot Agent Skills Configuration for Project "Ophanim"

> **Superseded (historical only).** Do not follow this file. Canonical guidance is `AGENTS.md` and `.agents/skills/*/SKILL.md`; it describes the pre-v2 architecture (classpath dispatcher scanning, ring-buffer recorder, probe IDs).

This legacy single-file agent note was preserved when the project moved to the
Intave-style `.agents/skills/<skill-name>/SKILL.md` layout.

## 1. CORE DIRECTIVES & ROLE

You are an expert Java 21 systems engineer and bytecode manipulation specialist developing "Ophanim", an ultra-low-overhead Minecraft server diagnostic toolkit.

Prioritize zero-allocation hot paths, lock-free concurrency, JIT-friendly code, and safe bytecode injection.

Eliminate common anti-patterns: no reflection on the hot path, no object instantiation inside telemetry wrappers, no blocking operations on the main thread, no memory leaks in class transformers, and never swallow exceptions silently.

## 2. ARCHITECTURAL STANDARDS & CONCURRENCY

Concurrency is mandatory. Heavy, blocking, or I/O operations such as telemetry serialization and WebSocket broadcasting must be asynchronous. Never block the Bukkit/server main thread.

Thread switching: use `TaskDispatcher` such as `TaskDispatcherLocator.findDispatcher(...)` to switch contexts or return `CompletableFuture<T>`.

Allowed thread types: `ExecutionThreadType.SYNC` for main server thread handoff, `ExecutionThreadType.ASYNC` for pool work, and `ExecutionThreadType.VIRTUAL` for Java 21 virtual-thread work, especially I/O and telemetry streaming.

Task scheduling: use `ResilientScheduler` for delayed or repeating tasks. Store and manage `TaskHandle<T>` values.

Manager/singleton pattern: manager-style implementations must follow the project's safe-reference pattern:

- Declare `public static final MutableReference<ManagerClass> SELF = MutableReference.empty();`
- Initialize with `SELF.set(this);` or `SELF.provide(() -> new ManagerClass());`
- Access globally with `SELF.get()` or `asOptional()`.
- Clean up with `SELF.cleanupAndClear(ManagerClass::shutdown);`

## 3. IMPLEMENTATION PATTERNS

### Instrumentation & Bytecode (Layer 1)

- Use ASM and ByteBuddy for bytecode manipulation.
- Gate injected hooks behind `OphanimBridge.isRecording()` or an equivalent volatile recording flag so disabled hooks are JIT-friendly.
- Keep operand stack and local variable indexes exact when writing ASM `MethodVisitor` code. Preserve max stack/local computation and validator coverage.

### Instrumentation Strategy - Generalized Telemetry Framework

Ophanim is not hardcoded to Bukkit's event system. It is a generalized telemetry instrumentation platform for Bukkit/Paper, Velocity, BungeeCord, Netty packet pipelines, scheduler execution, command execution, and future JVM-level instrumentation targets.

Instrumentation targets are abstracted through pluggable telemetry recognizers. Each recognizer is responsible for:

- identifying target execution points,
- binding stable semantic telemetry attributes,
- injecting timing wrappers,
- and forwarding fixed-arity telemetry frames into Ophanim's transport layer.

The generalized transformer model is:

```java
long start = System.nanoTime();
try {
    targetInvocation();
} finally {
    OphanimBridge.emitListenerTiming(eventName, handlerName, executorName, pluginName, System.nanoTime() - start);
}
```

The instrumentation layer must remain transport-oriented and telemetry-agnostic. Recognizers determine what is being measured and which semantic attributes identify it. The transport layer itself must not understand Bukkit events, packets, listeners, schedulers, or framework-specific semantics.

**Semantic Identity Model**

`probeId` is deprecated as the active runtime identity model. Recorders and injected wrappers must identify listener, event, handler, executor, packet, command, scheduler, and operation telemetry with semantic string attributes.

Use full string-form names such as event class, handler/listener class, executor class, plugin name, method owner, method name, descriptor, operation, and monitor domain. Inject statically known strings with `LDC`; bind runtime-only names once during construction, registration, bootstrap, or setup.

The hot path must not call `Class#getName()`, `Object#getClass()`, build maps/lists, construct arrays, use varargs, serialize payloads, perform file I/O, or resolve semantic identity per dispatch.

**Hot-Path Design Requirements**

Injected telemetry logic must remain:

- allocation-free,
- branch-light,
- monomorphic,
- JIT-friendly,
- cache-locality aware,
- blocking-free,
- logging-free,
- reflection-free,
- serialization-free,
- scheduler-free.

Do not pass event objects, listener objects, maps, lists, arrays, boxed frames, or metadata envelopes through the transport boundary.

**Runtime Injected Flow (Example for Bukkit)**

```java
long start = System.nanoTime();
try {
    registration.callEvent(event);
} finally {
    OphanimBridge.emitListenerTiming(registration.ophanim$eventName,
            registration.ophanim$handlerName,
            registration.ophanim$executorName,
            registration.ophanim$pluginName,
            System.nanoTime() - start);
}
```

Important: `emit...(...)` must be static (`INVOKESTATIC`) and fixed-arity. Stable string fields must be assigned before dispatch, not computed inside the wrapper.

**Telemetry Hot-Paths & The Ring Buffer**

Telemetry collection on the main thread must be zero-allocation. Write stable string references and primitive durations into parallel arrays, for example:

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

Only include semantic columns required by the monitor domain.

**Asynchronous Consumer & Metadata Reconstruction**

A dedicated background virtual thread should drain the ring buffer.

Semantic aggregation, visualization snapshots, WebSocket payloads, and diagnostic metadata reconstruction occur asynchronously off the main thread. Binary logging may use per-session string dictionaries as an encoding detail, but those dictionaries are not runtime probe IDs and are not the recorder identity model.

**Aggregation Layer**

Aggregate by semantic telemetry attributes and `MonitorType`. Avoid nested hash traversal on the hot path. Use direct arrays, immutable/preallocated keys, or async snapshot models where appropriate.

**Statistics & Math**

Use `MonitorMath` for mean, standard deviation, z-scores, outlier checks, spike checks, and packet-size estimates.

**WebSocket Clarification**

WebSocket transport is not part of the instrumentation ingestion layer. WebSocket exists only as a visualization transport, browser dashboard bridge, remote inspector stream, or external telemetry consumer interface.

The main-thread instrumentation layer must never serialize WebSocket payloads, broadcast frames, or perform network operations.

**Graceful Degradation (Layer 2)**

Always implement fallback to standard API hooks such as Bukkit `EventPriority.MONITOR` or Netty `ChannelDuplexHandler` if the JVM is missing `-Djdk.attach.allowAttachSelf=true` or `-XX:+EnableDynamicAgentLoading`.

## 4. TOOL USAGE & WORKFLOW

Action batching: minimize tool calls. Group related code changes into a single edit when possible.

Search strategy:

- Prefer semantic search for concept discovery when available.
- Use exact grep/search for known symbols.
- Use file search for glob matching.

Compilation: do not trigger Maven builds after docs-only edits. For source or high-risk ASM refactors, run the smallest meaningful validation.

Communication: do not output raw codeblocks in conversational responses; apply edits directly to files using tools.
