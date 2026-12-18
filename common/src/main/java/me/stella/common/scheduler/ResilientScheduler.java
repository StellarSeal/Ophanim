package me.stella.common.scheduler;

import me.stella.common.logging.OphanimLogger;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ResilientScheduler implements AutoCloseable {

    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);

    private final Logger logger;
    private final ExecutorService asyncExecutor;
    private final ExecutorService virtualExecutor;
    private final ScheduledExecutorService timingExecutor;
    private final AtomicLong skippedRuns = new AtomicLong();
    private final AtomicLong lastHeartbeatMillis = new AtomicLong(System.currentTimeMillis());

    public ResilientScheduler(int asyncThreadCount) {
        this(OphanimLogger.shared(), asyncThreadCount);
    }

    public ResilientScheduler(Logger logger, int asyncThreadCount) {
        this.logger = Objects.requireNonNull(logger, "logger cannot be null");

        int safeAsyncThreads = Math.max(1, asyncThreadCount);
        this.asyncExecutor = Executors.newFixedThreadPool(safeAsyncThreads, namedFactory("ophanim-async"));
        this.virtualExecutor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("ophanim-virtual-", 0).factory());

        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(
                Math.max(2, Math.min(4, safeAsyncThreads)),
                namedFactory("ophanim-timer")
        );
        scheduler.setRemoveOnCancelPolicy(true);
        // Pending delayed tasks must not hold close() open until their delay elapses.
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        this.timingExecutor = scheduler;

        // Dedicated heartbeat to detect timer stalls.
        this.timingExecutor.scheduleAtFixedRate(
                () -> lastHeartbeatMillis.set(System.currentTimeMillis()),
                0,
                1,
                TimeUnit.SECONDS
        );
    }

    public static int detectCpuCores() {
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    public static int computeAsyncThreads(int cores, int multiplier, int minimum) {
        int normalizedCores = Math.max(1, cores);
        int normalizedMultiplier = Math.max(1, multiplier);
        int normalizedMinimum = Math.max(1, minimum);
        return Math.max(normalizedMinimum, Math.min(32, normalizedCores * normalizedMultiplier));
    }

    public TaskHandle<Void> async(Runnable task) {
        Objects.requireNonNull(task, "task cannot be null");
        return submit(asyncExecutor, () -> {
            task.run();
            return null;
        }, "async");
    }

    public <T> TaskHandle<T> async(Callable<T> task) {
        Objects.requireNonNull(task, "task cannot be null");
        return submit(asyncExecutor, task, "async-callable");
    }

    public TaskHandle<Void> virtual(Runnable task) {
        Objects.requireNonNull(task, "task cannot be null");
        ClassLoader callerLoader = Thread.currentThread().getContextClassLoader();
        return submit(virtualExecutor, () -> {
            Thread.currentThread().setContextClassLoader(callerLoader);
            task.run();
            return null;
        }, "virtual");
    }

    public <T> TaskHandle<T> virtual(Callable<T> task) {
        Objects.requireNonNull(task, "task cannot be null");
        ClassLoader callerLoader = Thread.currentThread().getContextClassLoader();
        return submit(virtualExecutor, () -> {
            Thread.currentThread().setContextClassLoader(callerLoader);
            return task.call();
        }, "virtual-callable");
    }

    public TaskHandle<Void> scheduleAsync(Duration delay, Runnable task) {
        Objects.requireNonNull(task, "task cannot be null");
        return schedule(delay, () -> {
            task.run();
            return null;
        }, asyncExecutor, "async-delayed");
    }

    public <T> TaskHandle<T> scheduleAsync(Duration delay, Callable<T> task) {
        return schedule(delay, task, asyncExecutor, "async-delayed-callable");
    }

    public TaskHandle<Void> scheduleVirtual(Duration delay, Runnable task) {
        Objects.requireNonNull(task, "task cannot be null");
        ClassLoader callerLoader = Thread.currentThread().getContextClassLoader();
        return schedule(delay, () -> {
            Thread.currentThread().setContextClassLoader(callerLoader);
            task.run();
            return null;
        }, virtualExecutor, "virtual-delayed");
    }

    public <T> TaskHandle<T> scheduleVirtual(Duration delay, Callable<T> task) {
        ClassLoader callerLoader = Thread.currentThread().getContextClassLoader();
        return schedule(delay, () -> {
            Thread.currentThread().setContextClassLoader(callerLoader);
            return task.call();
        }, virtualExecutor, "virtual-delayed-callable");
    }

    public TaskHandle<Void> scheduleAsyncAtFixedRate(Duration initialDelay, Duration period, Runnable task) {
        return scheduleAtFixedRate(initialDelay, period, task, asyncExecutor, "async-periodic");
    }

    public TaskHandle<Void> scheduleVirtualAtFixedRate(Duration initialDelay, Duration period, Runnable task) {
        ClassLoader callerLoader = Thread.currentThread().getContextClassLoader();
        return scheduleAtFixedRate(initialDelay, period, () -> {
            Thread.currentThread().setContextClassLoader(callerLoader);
            task.run();
        }, virtualExecutor, "virtual-periodic");
    }

    public long millisSinceLastHeartbeat() {
        return Math.max(0L, System.currentTimeMillis() - lastHeartbeatMillis.get());
    }

    @Override
    public void close() {
        // Stop periodic/delayed triggers first so no new work is queued, then drain in-flight work.
        timingExecutor.shutdown();
        virtualExecutor.shutdown();
        asyncExecutor.shutdown();
        long deadline = System.nanoTime() + CLOSE_TIMEOUT.toNanos();
        boolean interrupted = false;
        try {
            for (ExecutorService executor : new ExecutorService[]{timingExecutor, asyncExecutor, virtualExecutor}) {
                long remaining = deadline - System.nanoTime();
                try {
                    if (remaining <= 0 || !executor.awaitTermination(remaining, TimeUnit.NANOSECONDS)) {
                        break;
                    }
                } catch (InterruptedException exception) {
                    interrupted = true;
                    break;
                }
            }
        } finally {
            timingExecutor.shutdownNow();
            virtualExecutor.shutdownNow();
            asyncExecutor.shutdownNow();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Number of fixed-rate runs skipped because the previous run was still executing. */
    public long skippedRuns() {
        return skippedRuns.get();
    }

    private <T> TaskHandle<T> submit(ExecutorService executor, Callable<T> task, String taskType) {
        CompletableFuture<T> status = new CompletableFuture<>();
        final Future<?> future;

        try {
            future = executor.submit(() -> {
                try {
                    T result = task.call();
                    status.complete(result);
                    return result;
                } catch (Throwable throwable) {
                    status.completeExceptionally(throwable);
                    logger.log(Level.WARNING, "Unhandled scheduler error in " + taskType, throwable);
                    return null;
                }
            });
        } catch (Throwable throwable) {
            status.completeExceptionally(throwable);
            logger.log(Level.WARNING, "Unhandled scheduler error in " + taskType, throwable);
            return TaskHandle.completed(status);
        }

        return new DefaultTaskHandle<>(status, mayInterruptIfRunning -> {
            boolean cancelled = future.cancel(mayInterruptIfRunning);
            if (cancelled && !status.isDone()) {
                status.cancel(mayInterruptIfRunning);
            }
            return cancelled;
        });
    }

    private <T> TaskHandle<T> schedule(Duration delay,
                                       Callable<T> task,
                                       ExecutorService executor,
                                       String taskType) {
        Objects.requireNonNull(delay, "delay cannot be null");
        Objects.requireNonNull(task, "task cannot be null");

        CompletableFuture<T> status = new CompletableFuture<>();
        AtomicReference<Future<?>> delegateFutureRef = new AtomicReference<>();
        long delayMillis = Math.max(0L, delay.toMillis());

        final ScheduledFuture<?> timerFuture;
        try {
            timerFuture = timingExecutor.schedule(() -> {
                if (status.isCancelled()) {
                    return;
                }
                try {
                    Future<?> delegateFuture = executor.submit(() -> {
                        try {
                            T result = task.call();
                            status.complete(result);
                        } catch (Throwable throwable) {
                            status.completeExceptionally(throwable);
                            logger.log(Level.WARNING, "Unhandled scheduler error in " + taskType, throwable);
                        }
                    });
                    delegateFutureRef.set(delegateFuture);
                } catch (Throwable throwable) {
                    status.completeExceptionally(throwable);
                    logger.log(Level.WARNING, "Unhandled scheduler error in " + taskType, throwable);
                }
            }, delayMillis, TimeUnit.MILLISECONDS);
        } catch (Throwable throwable) {
            status.completeExceptionally(throwable);
            logger.log(Level.WARNING, "Unhandled scheduler error in " + taskType, throwable);
            return TaskHandle.completed(status);
        }

        return new DefaultTaskHandle<>(status, mayInterruptIfRunning -> {
            boolean cancelled = timerFuture.cancel(mayInterruptIfRunning);
            Future<?> delegateFuture = delegateFutureRef.get();
            if (delegateFuture != null) {
                cancelled |= delegateFuture.cancel(mayInterruptIfRunning);
            }
            if (cancelled && !status.isDone()) {
                status.cancel(mayInterruptIfRunning);
            }
            return cancelled;
        });
    }

    private TaskHandle<Void> scheduleAtFixedRate(Duration initialDelay,
                                                 Duration period,
                                                 Runnable task,
                                                 ExecutorService executor,
                                                 String taskType) {
        Objects.requireNonNull(initialDelay, "initialDelay cannot be null");
        Objects.requireNonNull(period, "period cannot be null");
        Objects.requireNonNull(task, "task cannot be null");

        CompletableFuture<Void> status = new CompletableFuture<>();
        long delayMillis = Math.max(0L, initialDelay.toMillis());
        long periodMillis = Math.max(1L, period.toMillis());

        AtomicBoolean running = new AtomicBoolean();
        ScheduledFuture<?> future = timingExecutor.scheduleAtFixedRate(
                () -> {
                    if (!running.compareAndSet(false, true)) {
                        skippedRuns.incrementAndGet();
                        return;
                    }
                    try {
                        executor.execute(() -> {
                            try {
                                task.run();
                            } catch (Throwable throwable) {
                                status.completeExceptionally(throwable);
                                logger.log(Level.WARNING, "Unhandled scheduler error in " + taskType, throwable);
                            } finally {
                                running.set(false);
                            }
                        });
                    } catch (Throwable throwable) {
                        running.set(false);
                        throw throwable;
                    }
                },
                delayMillis,
                periodMillis,
                TimeUnit.MILLISECONDS
        );

        return new DefaultTaskHandle<>(status, mayInterruptIfRunning -> {
            boolean cancelled = future.cancel(mayInterruptIfRunning);
            if (cancelled && !status.isDone()) {
                status.complete(null);
            }
            return cancelled;
        });
    }

    private static ThreadFactory namedFactory(String baseName) {
        AtomicInteger sequence = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, baseName + "-" + sequence.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }

    @FunctionalInterface
    private interface CancelAction {
        boolean cancel(boolean mayInterruptIfRunning);
    }

    private static final class DefaultTaskHandle<T> implements TaskHandle<T> {

        private final CompletableFuture<T> status;
        private final CancelAction cancelAction;

        private DefaultTaskHandle(CompletableFuture<T> status, CancelAction cancelAction) {
            this.status = status;
            this.cancelAction = cancelAction;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            return cancelAction.cancel(mayInterruptIfRunning);
        }

        @Override
        public CompletableFuture<T> status() {
            return status;
        }
    }

    public interface TaskHandle<T> {
        TaskHandle<Void> NO_OP = completed(CompletableFuture.completedFuture(null));

        boolean cancel(boolean mayInterruptIfRunning);

        CompletableFuture<T> status();

        default boolean cancel() {
            return cancel(false);
        }

        static <T> TaskHandle<T> completed(CompletableFuture<T> status) {
            return new DefaultTaskHandle<>(status, ignored -> false);
        }
    }
}
