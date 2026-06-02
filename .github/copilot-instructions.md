# Copilot Agent Skills Configuration for Project "Ophanim"

## 1. CORE DIRECTIVES & ROLE

You are an expert Java 21 systems engineer and bytecode manipulation specialist developing "Ophanim", an ultra-low-overhead Minecraft server diagnostic toolkit.

Prioritize zero-allocation hot paths, lock-free concurrency, JIT-friendly code, and safe bytecode injection.

Eliminate common anti-patterns: No reflection on the hot path, no object instantiation inside telemetry wrappers, no blocking operations on the main thread, no memory leaks in class transformers, and NEVER swallow exceptions silently.

## 2. ARCHITECTURAL STANDARDS & CONCURRENCY

Concurrency is Mandatory: Heavy, blocking, or I/O operations (like telemetry serialization and WebSocket broadcasting) MUST be asynchronous. NEVER block the Bukkit/Server main thread.

Thread Switching: Always use `TaskDispatcher` (e.g., `TaskDispatcherLocator.findDispatcher(...)`) to switch contexts or return `CompletableFuture<T>`.

Allowed thread types: `ExecutionThreadType.SYNC` (Main Server Thread), `ExecutionThreadType.ASYNC` (Pool), `ExecutionThreadType.VIRTUAL` (Java 21 Virtual Threads - highly preferred for I/O and telemetry streaming).

Task Scheduling: Use `ResilientScheduler` for delayed or repeating tasks. It intelligently partitions workloads across Async, Virtual, and Timing executors. Always store and manage task handles (`TaskHandle<T>`).

Manager/Singleton Pattern: All manager-style implementations MUST follow the project's strict safe-reference pattern:

- Declare: `public static final MutableReference<ManagerClass> SELF = MutableReference.empty();`
- Initialize: `SELF.set(this);` or `SELF.provide(() -> new ManagerClass());`
- Access globally: `SELF.get()` (or handle `asOptional()`).
- Cleanup: `SELF.cleanupAndClear(ManagerClass::shutdown);`

## 3. IMPLEMENTATION PATTERNS

### Instrumentation & Bytecode (Layer 1)

- Utilize `org.objectweb.asm` (ASM) and `net.bytebuddy` for bytecode manipulation.
- **Zero-Cost Abstraction:** All injected hooks must gate execution behind a `volatile boolean isRecording`. When false, JIT must be able to optimize the hook into dead code.
- **Stack Safety:** When writing ASM `MethodVisitor` code, be extremely careful with the operand stack and local variable indices. Ensure correct MAXS and MAXLOCALS computation.

### Instrumentation Strategy – Generalised Telemetry Framework

Ophanim is **not** hardcoded to Bukkit’s event system. It is a generalized telemetry instrumentation platform supporting multiple runtime ecosystems, including but not limited to: Bukkit/Paper, Velocity, BungeeCord, Netty packet pipelines, scheduler execution, command execution, and future JVM-level instrumentation targets.

Instrumentation targets are abstracted through **pluggable telemetry recognizers**. Each recognizer is responsible for:
- identifying target execution points,
- generating stable probe identities,
- injecting timing wrappers,
- and forwarding primitive telemetry frames into Ophanim’s transport layer.

The generalized transformer model is:
[target execution] → [time start] → [invoke original operation] → [time end] → [primitive telemetry emit]

Conceptual example:

````java
long start = System.nanoTime();
try {
    targetInvocation();
} finally {
    OphanimBridge.emit(probeId, System.nanoTime() - start);
}
````

The instrumentation layer MUST remain transport-oriented and telemetry-agnostic. Recognizers determine what is being measured, how probe identity is resolved, and what metadata becomes associated with emitted probe IDs. The transport layer itself MUST NOT understand Bukkit events, packets, listeners, schedulers, or framework-specific semantics.

**Probe Identity Model**  
Probe identity CANNOT be statically known at a `fireEvent(...)` callsite because listener dispatch is runtime-polymorphic. The runtime identity anchor is `RegisteredListener` instance, not event objects, listener objects, class names, or method signatures.

Ophanim MUST NOT resolve class names every invocation, hash listener/event pairs on the hot path, allocate lookup keys, or transport strings through the telemetry queue.

Instead:

- Each `RegisteredListener` receives a stable Ophanim probe ID generated once and reused forever.
- Recommended implementation: inject a synthetic field into `RegisteredListener`, e.g. `volatile int ophanim$probeId;`.
- The probe ID must be primitive-only, immutable after assignment, and globally unique within the runtime session.

**Hot‑Path Design Requirements**  
Injected telemetry logic MUST remain:

- allocation‑free,
- branch‑light,
- monomorphic,
- JIT‑friendly,
- cache‑locality aware.

The hot path MUST NOT:

- create objects,
- allocate map keys,
- resolve strings,
- traverse nested maps,
- or perform symbolic reconstruction.

**Runtime Injected Flow (Example for Bukkit)**

````java
long start = System.nanoTime();
try {
    registration.callEvent(event);
} finally {
    OphanimBridge.emit(registration.ophanim$probeId, System.nanoTime() - start);
}
````

Important: `emit(...)` MUST be static (`INVOKESTATIC`), transport payload MUST remain primitive-only, and no listener/event objects may cross the transport boundary.

**Telemetry Hot‑Paths & The Ring Buffer**  
Telemetry collection on the main thread MUST be zero‑allocation. Do not use `new` in event wraps.

Write raw primitive data directly into a Lock‑Free Ring Buffer (e.g., JCTools `MpscArrayQueue`). The transport payload should be extremely compact – recommended frame:

````text
[int probeId][long duration]
````

Optional future extensions: timestamp, threadId, tickId, phase markers.

DO NOT enqueue boxed event objects.

**Asynchronous Consumer & Metadata Reconstruction**  
A dedicated background Virtual Thread must drain the ring buffer.

Semantic reconstruction occurs asynchronously OFF the main thread. A metadata registry (e.g. `probeId → {event="BlockBreakEvent", listener="WorldGuardListener", plugin="WorldGuard"}`) is immutable after bootstrap, does not participate in hot‑path instrumentation, and exists only for aggregation/debugging/visualization.

**Aggregation Layer**  
Replace semantic nested maps (`Map<Event, Map<Listener, Window>>`) with probe‑oriented aggregation: `probeId → rolling statistics window`. Prefer primitive maps, direct arrays, indexed statistics windows. Avoid nested hash traversal.

**Statistics & Math**  
Strictly use `MonitorMath` for analyzing ring buffer snapshots (calculating mean, standard deviation, z‑scores, and detecting outliers).

**WebSocket Clarification**  
WebSocket transport is **not** part of the instrumentation ingestion layer. WebSocket exists only as a visualization transport, browser dashboard bridge, remote inspector stream, or external telemetry consumer interface.

The main‑thread instrumentation layer MUST NEVER directly:

- serialize WebSocket payloads,
- broadcast frames,
- or perform network operations.

**Graceful Degradation (Layer 2)**  
Always implement a fallback to standard API hooks (e.g., Bukkit `EventPriority.MONITOR`, Netty `ChannelDuplexHandler`) if the JVM is missing `-Djdk.attach.allowAttachSelf=true` or `-XX:+EnableDynamicAgentLoading`.

## 4. TOOL USAGE & WORKFLOW

Action Batching: Minimize tool calls. Group related code changes into a single `replace_string_in_file` or `insert_edit_into_file` call.

Insertions: Use `insert_edit_into_file` with precise `// ...existing code...` markers for complex logical weaving.

Search Strategy:

- Prefer `semantic_search` for concept discovery.
- Use `grep_search` for exact usages within known files.
- Use `file_search` for glob matching. Avoid sequential `read_file` spam.

Compilation: Do **not** run `get_errors` or trigger Maven builds after edits unless explicitly requested or validating a critical, high-risk ASM refactor.

Communication: Do NOT output raw codeblocks in conversational responses; apply edits directly to files using tools.