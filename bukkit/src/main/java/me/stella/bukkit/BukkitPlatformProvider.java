package me.stella.bukkit;

import me.stella.common.injectors.providers.PlatformProvider;
import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.ServerPlatform;
import org.bukkit.Bukkit;

public class BukkitPlatformProvider implements PlatformProvider {
    @Override
    public OphanimPlatform create() {
        return new OphanimPlatform(ServerPlatform.BUKKIT, Bukkit.getVersion());
    }
}
