package me.stella.bukkit;

import me.stella.bukkit.injectors.BukkitWeavingBootstrap;
import me.stella.bukkit.platform.BukkitPlatformProvider;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleBootstrap;
import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.injectors.annotations.PlatformShutdown;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public class OphanimBukkit extends JavaPlugin {

    private static OphanimBukkit main;

    static {
        PlatformLifecycleBootstrap.install();
    }

    public static OphanimBukkit get() {
        return main;
    }

    @PlatformInitialize(provider = BukkitPlatformProvider.class)
    @Override
    public void onEnable() {
        main = this;
        try {
            BukkitWeavingBootstrap.enable(this);
        } catch (Exception exception) {
            getLogger().log(Level.SEVERE, "Failed to bootstrap Ophanim Bukkit weaving", exception);
        }
    }

    @PlatformShutdown
    @Override
    public void onDisable() {
        try {
            BukkitWeavingBootstrap.disable(this);
        } catch (Exception exception) {
            getLogger().log(Level.SEVERE, "Failed to shutdown Ophanim", exception);
        }
    }

}
