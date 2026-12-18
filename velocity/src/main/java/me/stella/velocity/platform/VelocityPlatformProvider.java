package me.stella.velocity.platform;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.velocity.OphanimVelocity;
import me.stella.velocity.dispatcher.VelocityTaskDispatcher;

public class VelocityPlatformProvider implements PlatformProvider {

    @Override
    public OphanimPlatform create() {
        return new OphanimPlatform(ServerPlatform.VELOCITY,
                OphanimVelocity.server().getVersion().getVersion(),
                OphanimVelocity.dataDirectory());
    }

    @Override
    public TaskDispatcher dispatcher() {
        return new VelocityTaskDispatcher();
    }
}
