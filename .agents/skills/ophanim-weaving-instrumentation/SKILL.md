---
name: ophanim-weaving-instrumentation
description: Ophanim guidance for bytecode weaving, ASM transforms, ByteBuddy dynamic attachment, patch annotations, class forks, function injections, smart target recognizers, and transform validation. Use before editing code under common/src/main/java/me/stella/common/injectors/weave or platform injectors/patches/recognizers in bukkit or velocity.
---

# Ophanim Weaving Instrumentation

## Required reading

Read this skill before touching runtime weaving, patch annotations, target matching, ASM transforms, platform patch classes, or platform recognizers.

Important anchors:

- `common/src/main/java/me/stella/common/injectors/weave/OphanimWeaveBootstrap.java`
- `common/src/main/java/me/stella/common/injectors/weave/model/PatchDefinitionFactory.java`
- `common/src/main/java/me/stella/common/injectors/weave/transform/OphanimWeaveEngine.java`
- `common/src/main/java/me/stella/common/injectors/weave/transform/ClassForkTransformer.java`
- `common/src/main/java/me/stella/common/injectors/weave/transform/FunctionInjectionTransformer.java`
- `common/src/main/java/me/stella/common/injectors/weave/verify/PatchValidator.java`
- `bukkit/src/main/java/me/stella/bukkit/injectors`

## Pipeline

The platform bootstrap builds a `PatchRegistry`, then `OphanimWeaveBootstrap.enable(...)` validates patches, initializes `OphanimBridge`, finds `Instrumentation`, installs `OphanimClassFileTransformer`, and retransforms already-loaded targets when supported.

`PatchRegistry` sorts class forks before function injections, then by priority and patch id. Preserve that ordering because function injections may depend on fields or methods copied by class forks.

`OphanimWeaveEngine` reads target bytes with ASM, applies matching patches, writes frames and maxs through `OphanimClassWriter`, and verifies the transformed class is readable. Do not bypass marker fields, diagnostics, or bytecode verification as part of normal edits.

## Patch modes

Use `@OphanimPatch` with a stable unique `id`, `mode`, `target`, and explicit `required` value.

For `PatchMode.CLASS_FORK`:

- Fields and methods are copied from the patch class into the target class.
- Static fork members require `@ForkStaticAllowed(reason = "...")`.
- Existing method replacement requires `@OverwriteForkMember(reason = "...")`.
- Copied members are synthetic.
- Constructors and class initializers from the patch class are not copied.
- Use class forks to add stable semantic string fields only when runtime identity must be bound once on the target instance.

For `PatchMode.FUNCTION_INJECTION`:

- Add `@InjectFunction` at the patch class level.
- Select the target method with `@MethodTarget`.
- Select the statement with `@At` using invocation, declaration, or opcode selectors.
- Hooks must be exactly one static `before(...)` and/or `after(...)` method depending on `InjectionMode`.
- Every hook parameter must use a capture annotation: `@Receiver`, `@Argument`, `@Local`, or `@BeforeResult`.
- Declaration selectors require local variable table metadata. Prefer exact invocation or opcode selectors when debug local metadata may be absent.
- Opcode selectors currently support exact opcode values plus `return` and `throw` keywords; `break` and `continue` are intentionally unsupported.

## Hot-path safety

Instrumentation hot paths must stay allocation-free, blocking-free, logging-free, reflection-free, serialization-free, scheduler-free, and fixed-arity.

Do not put these in injected listener or telemetry paths:

- `new`
- reflection, `MethodHandle`, `Class#getName()`, or `Object#getClass()` work
- string construction, class-name lookup, stack walking, or annotation scanning
- boxed telemetry frames, wrapper objects, arrays, varargs, maps, or lists
- map-key allocation, nested map traversal, or per-call semantic lookup
- JSON or binary serialization
- network, WebSocket, file I/O, logging, or scheduler blocking

Gate runtime work behind `OphanimBridge.isRecording()` or `WeaveRuntimeFlags.recording()` where possible. Emit stable semantic string references and primitive measurements through static fixed-arity bridge methods, for example `OphanimBridge.emitListenerTiming(eventName, handlerName, executorName, pluginName, durationNanos)`.

Inject `LDC` string constants when semantic names are statically known. Bind runtime-only names once into stable fields during construction, registration, or setup; never compute class names or build semantic structures during each dispatch.

`HotPathSafetyVerifier` checks hook bytecode for allocations and reflection/invoke APIs. Keep it conservative and expand it when adding new risky injection features.

## Bukkit listener timing

The Bukkit optimized listener timing path should use:

- a semantic listener fork or setup hook that binds stable string fields such as event class, listener/handler class, executor class, and plugin name when the `RegisteredListener` is constructed or registered
- `SimplePluginManagerCallEventInjection`: function injection targeting `PluginManager.callEvent(Event)` and `RegisteredListener.callEvent(Event)`

Optimized wrappers may bypass generic hook calls, but they must directly emit only:

- stable semantic string fields or constants
- `System.nanoTime() - start`
- a static fixed-arity semantic bridge call

Preserve the no-allocation fast path. The `RegisteredListener` instance may remain the stable runtime anchor, but identity must be represented by semantic string references bound before dispatch. Do not pass event objects, listener objects, maps, lists, arrays, or metadata envelopes through the dispatch path.

## Smart target matching

Use exact targets when class names are stable. Use smart targets only when platform implementations vary by server fork or version.

Smart matching combines:

- direct name/interface hints
- target method presence
- requested invocation presence
- built-in Bukkit/Paper hints
- platform-specific `PlatformTargetRecognizer` scores

Add recognizers under the platform module that owns the target semantics. Keep recognizers structural and deterministic; they should inspect ASM class nodes, not instantiate platform objects or trigger plugin behavior.

## Failure behavior

Optional patches should fail closed into fallback behavior. Required patches or strict mode may throw transform failures.

When adding or changing patches:

- Keep `required = false` unless failure should abort the feature.
- Include diagnostics that explain what was matched or skipped.
- Keep fallback API hooks available for runtimes without `-Djdk.attach.allowAttachSelf=true` or `-XX:+EnableDynamicAgentLoading`.
- Validate with the smallest build or runtime path that exercises the patch.
