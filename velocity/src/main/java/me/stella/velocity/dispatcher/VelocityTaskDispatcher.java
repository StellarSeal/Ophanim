package me.stella.velocity.dispatcher;

import me.stella.common.scheduler.TaskDispatcher;
import me.stella.velocity.OphanimVelocity;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

public class VelocityTaskDispatcher extends TaskDispatcher {

    @Override
    public CompletableFuture<Void> runTaskSync(Runnable task) {
        CompletableFuture<Void> output = new CompletableFuture<>();
        OphanimVelocity.server().getScheduler().buildTask(OphanimVelocity.get(), () -> {
            try {
                task.run();
                output.complete(null);
            } catch (Throwable throwable) {
                output.completeExceptionally(throwable);
            }
        }).schedule();
        return output;
    }

    @Override
    public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
        CompletableFuture<T> output = new CompletableFuture<>();
        OphanimVelocity.server().getScheduler().buildTask(OphanimVelocity.get(), () -> {
            try {
                output.complete(task.call());
            } catch (Throwable throwable) {
                output.completeExceptionally(throwable);
            }
        }).schedule();
        return output;
    }
}
