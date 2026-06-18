---
name: ophanim-platform-bindings
description: Ophanim guidance for Bukkit and Velocity modules, plugin metadata, platform providers, TaskDispatcher implementations, lifecycle annotations, dynamic attach fallback, platform weaving bootstraps, and adding future platform binders. Use before editing bukkit or velocity modules, platform lifecycle wiring, dispatchers, recognizers, patch registries, plugin.yml, or platform POMs.
---

# Ophanim Platform Bindings

## Required reading

Read this skill before editing Bukkit, Velocity, or future platform modules.

Important anchors:

- `bukkit/src/main/java/me/stella/bukkit/OphanimBukkit.java`
- `bukkit/src/main/java/me/stella/bukkit/injectors/BukkitWeavingBootstrap.java`
- `bukkit/src/main/java/me/stella/bukkit/dispatcher/BukkitTaskDispatcher.java`
- `bukkit/src/main/java/me/stella/bukkit/platform/BukkitPlatformProvider.java`
- `bukkit/src/main/resources/plugin.yml`
- `velocity/src/main/java/me/stella/velocity/OphanimVelocity.java`
- `velocity/src/main/java/me/stella/velocity/injectors/VelocityWeavingBootstrap.java`
- `velocity/src/main/java/me/stella/velocity/dispatcher/VelocityTaskDispatcher.java`
- `velocity/src/main/java/me/stella/velocity/platform/VelocityPlatformProvider.java`
- `common/src/main/java/me/stella/common/bootstrap/lifecycle`

## Lifecycle model

Each platform entrypoint installs `PlatformLifecycleBootstrap` statically and marks lifecycle methods with:

- `@PlatformInitialize(provider = ...)`
- `@PlatformShutdown`

Dynamic lifecycle advice is attempted through ByteBuddy. If dynamic attach is unavailable, platform weaving bootstraps call `PlatformLifecycleInvoker` as a fallback.

Preserve both paths. Do not assume users always run with:

```text
-Djdk.attach.allowAttachSelf=true
-XX:+EnableDynamicAgentLoading
```

`DynamicAttachmentGuard` is the source of truth for dynamic attach requirements.

## Bukkit binding

`OphanimBukkit` extends `JavaPlugin`, sets the static plugin reference in `onEnable()`, and delegates to `BukkitWeavingBootstrap`.

`plugin.yml` is the Bukkit metadata source. Keep `load: STARTUP` unless the task explicitly changes boot timing.

`BukkitWeavingBootstrap` currently registers:

- `RegisteredListenerProbeFork`
- `SimplePluginManagerCallEventInjection`
- `BukkitPluginManagerRecognizer`

If weaving fails, `BukkitEventMonitorFallback.install(plugin)` is used. It is currently a low-precision placeholder warning; extend it cautiously if adding actual fallback monitoring.

`BukkitTaskDispatcher` is annotated with `@Platform(platform = ServerPlatform.BUKKIT)` and uses the Bukkit scheduler for `SYNC` handoff. Keep common code free of direct Bukkit scheduler calls.

## Velocity binding

`OphanimVelocity` uses Velocity's `@Plugin`, Guice injection, and event subscriptions for initialization and shutdown. It stores static access to the plugin and `ProxyServer`.

`VelocityWeavingBootstrap` currently enables `PatchRegistry.empty()` with no recognizers. Add Velocity-specific patches and recognizers here when a Velocity instrumentation feature exists.

`VelocityTaskDispatcher` is annotated with `@Platform(platform = ServerPlatform.VELOCITY)` and uses Velocity's scheduler for `SYNC` handoff.

## Platform providers and dispatcher lookup

Every supported platform needs:

- a `ServerPlatform` enum value
- a `PlatformProvider` implementation returning `OphanimPlatform`
- a concrete `TaskDispatcher` annotated with `@Platform`
- a platform entrypoint that owns native lifecycle hooks
- a weaving bootstrap that registers platform patches and fallback behavior

`TaskDispatcherLocator` scans the classpath with Guava `ClassPath` for concrete annotated dispatchers. If adding or moving dispatchers, preserve the annotation and no-arg constructor.

## Adding patches to platforms

Put platform-specific patch classes, recognizers, and fallback implementations in the platform module that owns the external API. Put reusable patch metadata and transform capabilities in `common`.

When adding a platform patch:

- Use stable patch ids prefixed by platform and target domain.
- Prefer exact targets when platform class names are stable.
- Use smart recognizers only for implementation classes that vary by server fork or version.
- Keep hot-path bridge calls static and fixed-arity, passing stable semantic string references and primitives.
- Keep fallback behavior available when dynamic weaving is unavailable.

## Validation focus

For platform metadata or dispatch changes, run the platform packaging command:

- `mvn -pl bukkit -am package`
- `mvn -pl velocity -am package`

For lifecycle or common weaving changes, also run `mvn -pl common test` or the smallest broader Maven command that covers the changed module graph.
