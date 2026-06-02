package me.stella.velocity.platform;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.platform.ServerPlatform;
import me.stella.velocity.OphanimVelocity;

public class VelocityPlatformProvider implements PlatformProvider {

    @Override
    public OphanimPlatform create() {
        return new OphanimPlatform(ServerPlatform.VELOCITY, OphanimVelocity.server().getVersion().getVersion());
    }
}
