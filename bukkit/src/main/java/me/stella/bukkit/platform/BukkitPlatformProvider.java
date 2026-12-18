package me.stella.bukkit.platform;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.platform.ServerPlatform;
import me.stella.bukkit.OphanimBukkit;
import me.stella.bukkit.dispatcher.BukkitTaskDispatcher;
import me.stella.common.scheduler.TaskDispatcher;
import org.bukkit.Bukkit;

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
}
