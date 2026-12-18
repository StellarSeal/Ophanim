---
name: ophanim-platform-bindings
description: Ophanim guidance for Bukkit and Velocity modules, plugin metadata, platform providers, TaskDispatcher implementations, lifecycle annotations, platform lifecycle via PlatformLifecycleInvoker, platform weaving bootstraps, and adding future platform binders. Use before editing bukkit or velocity modules, platform lifecycle wiring, dispatchers, recognizers, patch registries, plugin.yml, or platform POMs.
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

Per the v2 rewrite (D18): there is no agent attach at boot. Each platform entrypoint calls `PlatformLifecycleInvoker` directly for initialize and shutdown; there is no static `PlatformLifecycleBootstrap.install()`. Lifecycle methods may keep `@PlatformInitialize(provider = ...)` / `@PlatformShutdown` as metadata that the invoker reads.

Do not require `-Djdk.attach.allowAttachSelf=true` or `-XX:+EnableDynamicAgentLoading`. `DynamicAttachmentGuard` is only a Deep-Mode capability probe (Deep Mode is off in v1), not the source of truth for lifecycle.

## Bukkit binding

`OphanimBukkit` extends `JavaPlugin`, sets the static plugin reference in `onEnable()`, and delegates to `BukkitWeavingBootstrap`.

`plugin.yml` is the Bukkit metadata source. Keep `load: STARTUP`, `api-version: '1.21'`, and `softdepend: [spark]`; do not add a `libraries:` block (dependencies are shaded). The jar manifest carries `paperweight-mappings-namespace: mojang`.

The Bukkit patch registry is empty in v1 (Deep Mode off). `BukkitWeavingBootstrap` / `BukkitPluginManagerRecognizer` are retained for Deep Mode re-enablement; the probe-era `RegisteredListenerProbeFork` and `SimplePluginManagerCallEventInjection` are removed. Forward note: the listener collector will use executor swap (plan §4.5.1), not bytecode weaving.

`BukkitTaskDispatcher` is supplied by `BukkitPlatformProvider` and uses the Bukkit scheduler for `SYNC` handoff. Keep common code free of direct Bukkit scheduler calls.

## Velocity binding

`OphanimVelocity` uses Velocity's `@Plugin`, Guice injection, and event subscriptions for initialization and shutdown. It stores static access to the plugin and `ProxyServer`.

`VelocityWeavingBootstrap` currently enables `PatchRegistry.empty()` with no recognizers. Add Velocity-specific patches and recognizers here when a Velocity instrumentation feature exists.

`VelocityTaskDispatcher` is supplied by `VelocityPlatformProvider` and uses Velocity's scheduler for `SYNC` handoff.

## Platform providers and dispatchers

Every supported platform needs:

- a `ServerPlatform` enum value
- a `PlatformProvider` implementation returning `OphanimPlatform` and supplying the platform's `TaskDispatcher`
- a concrete `TaskDispatcher`
- a platform entrypoint that owns native lifecycle hooks and calls `PlatformLifecycleInvoker`
- a weaving bootstrap that registers platform patches (may be empty)

There is no classpath scanning: `TaskDispatcherLocator` is removed. Do not reintroduce Guava `ClassPath` or annotation scanning for dispatcher lookup.

## Adding patches to platforms

Put platform-specific patch classes, recognizers, and fallback implementations in the platform module that owns the external API. Put reusable patch metadata and transform capabilities in `common`.

When adding a platform patch:

- Use stable patch ids prefixed by platform and target domain.
- Prefer exact targets when platform class names are stable.
- Use smart recognizers only for implementation classes that vary by server fork or version.
- Keep hot-path bridge calls static and fixed-arity, passing stable semantic string references and primitives.
- Patches are Deep-Mode only in v1; keep a non-weaving fallback available.

## Validation focus

For platform metadata or dispatch changes, run the platform packaging command:

- `mvn -pl bukkit -am package`
- `mvn -pl velocity -am package`

For lifecycle or common weaving changes, also run `mvn -pl common test` or the smallest broader Maven command that covers the changed module graph.
