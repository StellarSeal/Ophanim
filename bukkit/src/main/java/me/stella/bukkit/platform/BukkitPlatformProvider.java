package me.stella.bukkit.platform;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.platform.ServerPlatform;
import me.stella.bukkit.OphanimBukkit;
import me.stella.bukkit.dispatcher.BukkitTaskDispatcher;
import me.stella.common.scheduler.TaskDispatcher;
import org.bukkit.Bukkit;

import java.util.logging.Handler;
import java.util.logging.LogRecord;

public class BukkitPlatformProvider implements PlatformProvider {

    @Override
    public OphanimPlatform create() {
        return new OphanimPlatform(ServerPlatform.BUKKIT, Bukkit.getVersion(),
                OphanimBukkit.get().getDataFolder().toPath());
    }

    @Override
    public TaskDispatcher dispatcher() {
        return new BukkitTaskDispatcher();
    }

    @Override
    public Handler logHandler() {
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                OphanimBukkit.get().getLogger().log(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
    }
}
