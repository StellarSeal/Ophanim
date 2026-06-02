package me.stella.bukkit;

import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.injectors.annotations.PlatformShutdown;
import org.bukkit.plugin.java.JavaPlugin;

public class OphanimBukkit extends JavaPlugin {

    private static OphanimBukkit main;

    public static OphanimBukkit get() {
        return main;
    }

    @PlatformInitialize(provider = BukkitPlatformProvider.class)
    @Override
    public void onEnable() {
        main = this;
    }

    @PlatformShutdown
    @Override
    public void onDisable() {

    }

}
