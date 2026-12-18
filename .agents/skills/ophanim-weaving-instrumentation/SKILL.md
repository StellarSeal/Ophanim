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

## Deep Mode status

Deep Mode (runtime weaving) is off in v1 (D1); the v1 collectors do not weave. `OphanimWeaveBootstrap` is transitional legacy and is reworked when Deep Mode is re-enabled. Before re-enabling, all of these are required:

- a bootstrap-visible sink for woven code (woven code must never reference plugin-classloader types)
- no schema-changing retransforms
- `TransformedClassRegistry` instead of marker fields
- a class-name prefilter
- a resettable transformer
- byte-based class hierarchy resolution
- recognizers for `PaperEventManager` (1.21) and `SimplePluginManager` (1.12)

## Pipeline

The platform bootstrap builds a `PatchRegistry`, then `OphanimWeaveBootstrap.enable(...)` validates patches, initializes `OphanimBridge`, finds `Instrumentation`, installs `OphanimClassFileTransformer`, and retransforms already-loaded targets when supported.

`PatchRegistry` sorts class forks before function injections, then by priority and patch id. Preserve that ordering because function injections may depend on fields or methods copied by class forks.

`OphanimWeaveEngine` reads target bytes with ASM, applies matching patches, writes frames and maxs through `OphanimClassWriter`, and verifies the transformed class is readable. Do not bypass diagnostics or bytecode verification. Marker fields are legacy; `TransformedClassRegistry` replaces them.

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

The probe-era fork and call-event injection are removed. In v1 the listener collector uses executor swap (plan §4.5.1), not weaving. If Deep Mode is re-enabled, any listener timing patch must bind stable semantic strings before dispatch, emit only string references plus `System.nanoTime() - start` through a static fixed-arity bridge call, and keep the no-allocation fast path. The semantic patch id is `bukkit.simple-plugin-manager.call-event.listener-timing-semantic`.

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
- Deep Mode needs dynamic attach (`DynamicAttachmentGuard` probes it); it must degrade to the non-weaving collectors when unavailable.
- Validate with the smallest build or runtime path that exercises the patch.
