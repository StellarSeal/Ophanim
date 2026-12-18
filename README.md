<div align="center">
  <br />
  <img src="public/logo.png" alt="Ophanim Logo" width="160" />
  <h1>Ophanim</h1>
  <p><strong>A zero-flag flight recorder and structured telemetry toolkit for Paper, Spigot, and Velocity</strong></p>

  <p>
    <a href="https://adoptium.net/"><img src="https://img.shields.io/badge/Java-21%2B-6366f1?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 21+" /></a>
    <a href="https://maven.apache.org/"><img src="https://img.shields.io/badge/Maven-3.9%2B-c71a36?style=for-the-badge&logo=maven&logoColor=white" alt="Maven 3.9+" /></a>
    <a href="https://papermc.io/"><img src="https://img.shields.io/badge/Platforms-Paper%20%7C%20Spigot%20%7C%20Velocity-16a34a?style=for-the-badge" alt="Platforms Paper | Spigot | Velocity" /></a>
    <img src="https://img.shields.io/badge/Status-Rewrite%20In%20Progress-d97706?style=for-the-badge" alt="Status Rewrite In Progress" />
    <img src="https://img.shields.io/badge/Version-2026.05-0ea5e9?style=for-the-badge" alt="Version 2026.05" />
  </p>

  <p>
    <a href="#goals--architecture">Goals &amp; Architecture</a> &nbsp;&bull;&nbsp;
    <a href="#alongside-spark">Alongside spark</a> &nbsp;&bull;&nbsp;
    <a href="#modules">Modules</a> &nbsp;&bull;&nbsp;
    <a href="#roadmap">Roadmap</a> &nbsp;&bull;&nbsp;
    <a href="#contributing">Contributing</a>
  </p>
</div>

> [!IMPORTANT]
> **P/S:** Ophanim is currently being rewritten, below is the new architecture in construction. No benchmark numbers or live metrics are published yet while the rewrite is underway.

---

**Ophanim** is a Java 21 diagnostic and telemetry toolkit for Minecraft servers and proxies. Instead of asking operators to pass special JVM agent flags just to see where ticks go, Ophanim is being redesigned around pure Java 21 platform hooks, lightweight Netty pipeline handlers, and Java Flight Recorder streams.

Rather than cloning an on-demand CPU profiler, Ophanim is built to run **alongside `spark`**: continuously watching tick boundaries, component counts, tail latencies, and JVM stalls in the background so transient spikes and off-CPU freezes are captured the moment they happen.

> [!NOTE]
> **Target Environment:** Java 21 or newer, Maven 3.9+, and Paper, Spigot, or Velocity. Bytecode weaving remains planned only as an optional deep-instrumentation mode when agent flags are provided.

---

## Goals &amp; Architecture

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>&#128268; Zero-Flag Core by Default</h3>
      <p>Core monitoring plugs into standard Java 21 and server surfaces &mdash; Bukkit/Paper <code>HandlerList</code> wrappers, Netty channel pipelines, tick boundaries, and JFR <code>RecordingStream</code> &mdash; with no <code>-javaagent</code>, <code>allowAttachSelf</code>, or dynamic agent flags required.</p>
    </td>
    <td width="50%" valign="top">
      <h3>&#129309; Built to Run Alongside spark</h3>
      <p><code>spark</code> excels at on-demand CPU flamegraphs. Ophanim focuses on continuous flight recording, exact per-component attribution, and off-CPU stall context &mdash; reading shared gauges via <code>spark-api</code> when installed instead of duplicating them.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>&#9889; Built for High-Throughput Hot Paths</h3>
      <p>Owned listener wrappers and channel-pinned Netty counters avoid reflective lookups and <code>CLASS_FORK</code> field injection. Main-thread timing updates single-writer, double-buffered epoch histograms with zero hot-path allocation, boxing, or blocking.</p>
    </td>
    <td width="50%" valign="top">
      <h3>&#128269; Slow-Tick Blackbox &amp; Pause Attribution</h3>
      <p>When a tick stalls, Ophanim aims to preserve a correlated timeline of the listeners, packets, GC pauses, safepoints, monitor locks, and synchronous main-thread file or socket I/O that overlapped it.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>&#128220; Structured Session Telemetry</h3>
      <p>Aggregation, percentile estimation, baseline drift detection, and JSON Lines session writers run asynchronously on Java 21 virtual threads, producing machine-readable logs suited for post-mortems, deploy diffs, and external dashboards.</p>
    </td>
    <td width="50%" valign="top">
      <h3>&#129516; Optional Deep Instrumentation</h3>
      <p>Ophanim's ASM and ByteBuddy weaving engine is retained as an opt-in layer for environments that enable agent attachment &mdash; extending reach to arbitrary target methods without blocking everyday server deployments.</p>
    </td>
  </tr>
</table>

---

## Alongside `spark`

| Question | `spark` | Ophanim (In Construction) |
| --- | --- | --- |
| **Which Java methods burned CPU during a profile?** | On-demand CPU stack sampler &amp; flamegraphs | Defers to `spark` (and reads `spark-api` gauges when present) |
| **What happened during a single random lag spike?** | Requires starting a profiler beforehand | Always-on slow-tick blackbox captures the offending tick timeline |
| **How many times did a listener or packet fire, and at what tail latency?** | Statistical sampling estimates | Exact call/byte counts, tick-budget share, and epoch tail histograms |
| **Did the main thread freeze on GC, a lock, or blocking I/O?** | CPU sampling under-weights off-CPU waits | Java 21 JFR `RecordingStream` tags GC pauses, safepoints, locks, and sync I/O |
| **Can sessions be diffed across server restarts?** | One-off web viewer snapshots | Structured per-session JSON Lines logs for automated diffing and alerts |

---

## Modules

| Module | Role |
| --- | --- |
| `common` | Shared lifecycle bootstrap, `TaskDispatcher` / `ResilientScheduler`, semantic component registry, double-buffered epoch histograms, JFR monitor, diagnostic aggregation, session JSONL writers, and optional ASM weave engine |
| `bukkit` | Paper/Spigot plugin entrypoint, `BukkitTaskDispatcher`, zero-flag listener &amp; Netty collectors, tick tracker, optional `spark-api` bridge, and optional Bukkit weave patches |
| `velocity` | Velocity plugin entrypoint, `VelocityTaskDispatcher`, proxy Netty/event collectors, and shared runtime bootstrap |

---

## Roadmap

- [ ] **Green Build &amp; Lifecycle Cleanup:** Resolve pending compile/test-harness gaps, fix dispatcher discovery and JSONL/scheduler shutdown paths, and align module packaging.
- [ ] **Core Metric Engine:** Introduce sealed semantic `ComponentId` descriptors, off-path registry slots, double-buffered `EpochHistogram` accounting, and wired slow-tick blackbox / session output.
- [ ] **Zero-Flag Bukkit &amp; JFR Collectors:** Implement `HandlerList` listener wrapping, Netty `ChannelDuplexHandler` packet accounting, Java 21 JFR pause/lock/I/O correlation, and read-only `spark-api` integration.
- [ ] **Velocity Collectors &amp; Optional Deep Mode:** Add proxy-side zero-flag collectors, decouple platform symbols from `common` weaving, and retire legacy `probeId` paths.
- [ ] **Verification &amp; Benchmarks:** Validate hot-path overhead with JMH microbenchmarks and live Paper/Velocity test runs before publishing performance figures.

---

## Contributing

Read [AGENTS.md](AGENTS.md) for the engineering constraints and [.agents/skills](.agents/skills) for module-specific guidance before modifying source files.
