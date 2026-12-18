package me.stella.bukkit;

import me.stella.bukkit.platform.BukkitPlatformProvider;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleInvoker;
import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.injectors.annotations.PlatformShutdown;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public class OphanimBukkit extends JavaPlugin {

    private static OphanimBukkit main;

    public static OphanimBukkit get() {
        return main;
    }

    @PlatformInitialize(provider = BukkitPlatformProvider.class)
    @Override
    public void onEnable() {
        main = this;
        try {
            PlatformLifecycleInvoker.initialize(this, "onEnable");
        } catch (Exception exception) {
            getLogger().log(Level.SEVERE, "Failed to start Ophanim", exception);
        }
    }

    @PlatformShutdown
    @Override
    public void onDisable() {
        try {
            PlatformLifecycleInvoker.shutdown(this, "onDisable");
        } catch (Exception exception) {
            getLogger().log(Level.SEVERE, "Failed to shutdown Ophanim", exception);
        }
    }

}
