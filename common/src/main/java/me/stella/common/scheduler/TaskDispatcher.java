package me.stella.common.scheduler;

import me.stella.common.utility.MutableReference;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

public abstract class TaskDispatcher {

    public static final MutableReference<TaskDispatcher> SELF = MutableReference.empty();

    private final ResilientScheduler scheduler;

    public TaskDispatcher() {
        this(new ResilientScheduler(ResilientScheduler.computeAsyncThreads(ResilientScheduler.detectCpuCores(), 2, 4)));
    }

    private TaskDispatcher(ResilientScheduler scheduler) {
        this.scheduler = scheduler;
    }

    public ResilientScheduler scheduler() {
        return scheduler;
    }

    public void close() {
        scheduler.close();
    }

    public CompletableFuture<Void> dispatch(ExecutionThreadType thread, Runnable runnable) {
        switch(thread) {
            case SYNC -> {
                return this.runTaskSync(runnable);
            }
            case ASYNC -> {
                return this.scheduler.async(runnable).status();
            }
            case VIRTUAL -> {
                return this.scheduler.virtual(runnable).status();
            }
            default -> {
                // Fail fast if an unmapped enum type is passed
                return CompletableFuture.failedFuture(
                        new IllegalArgumentException("Unsupported ExecutionThreadType: " + thread)
                );
            }
        }
    }

    public <T> CompletableFuture<T> fetch(ExecutionThreadType thread, Callable<T> callable) {
        switch(thread) {
            case SYNC -> {
                return this.callMethodSync(callable);
            }
            case ASYNC -> {
                return this.scheduler.async(callable).status();
            }
            case VIRTUAL -> {
                return this.scheduler.virtual(callable).status();
            }
            default -> {
                // Fail fast if an unmapped enum type is passed
                return CompletableFuture.failedFuture(
                        new IllegalArgumentException("Unsupported ExecutionThreadType: " + thread)
                );
            }
        }
    }

    public abstract CompletableFuture<Void> runTaskSync(Runnable task);

    public abstract <T> CompletableFuture<T> callMethodSync(Callable<T> task);

}
