package me.stella.bukkit.injectors;

import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

public final class BukkitEventMonitorFallback implements Listener {

    private BukkitEventMonitorFallback() {
    }

    public static void install(JavaPlugin plugin) {
        plugin.getLogger().warning("Ophanim weaving is unavailable; Bukkit event timing fallback is lower precision");
    }
}
