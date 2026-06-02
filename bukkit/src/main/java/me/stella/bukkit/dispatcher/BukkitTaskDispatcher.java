package me.stella.bukkit.dispatcher;

import me.stella.bukkit.OphanimBukkit;
import me.stella.common.injectors.annotations.Platform;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import org.bukkit.Bukkit;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

@Platform(platform = ServerPlatform.BUKKIT)
public class BukkitTaskDispatcher extends TaskDispatcher {

    @Override
    public CompletableFuture<Void> runTaskSync(Runnable task) {
        CompletableFuture<Void> output = new CompletableFuture<>();
        // Use the Bukkit scheduler directly to avoid BukkitRunnable object allocation
        Bukkit.getScheduler().runTask(OphanimBukkit.get(), () -> {
            try {
                task.run();
                output.complete(null); // Complete directly, no unnecessary thread hopping
            } catch(Throwable th) {
                output.completeExceptionally(th);
            }
        });
        return output;
    }

    @Override
    public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
        CompletableFuture<T> output = new CompletableFuture<>();
        Bukkit.getScheduler().runTask(OphanimBukkit.get(), () -> {
            try {
                T result = task.call();
                output.complete(result); // Complete directly
            } catch(Throwable th) {
                output.completeExceptionally(th);
            }
        });
        return output;
    }
}
