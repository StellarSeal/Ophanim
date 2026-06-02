package me.stella.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.proxy.ProxyServer;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleBootstrap;
import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.injectors.annotations.PlatformShutdown;
import me.stella.velocity.injectors.VelocityWeavingBootstrap;
import me.stella.velocity.platform.VelocityPlatformProvider;
import org.slf4j.Logger;

@Plugin(
        id = "ophanim",
        name = "Ophanim",
        version = "2026.05",
        authors = {"StellarSeal_"},
        description = "Velocity binder for project - Ophanim"
)
public class OphanimVelocity {

    private static OphanimVelocity main;
    private static ProxyServer proxyServer;

    private final ProxyServer server;
    private final Logger logger;

    static {
        PlatformLifecycleBootstrap.install();
    }

    @Inject
    public OphanimVelocity(ProxyServer server, Logger logger) {
        this.server = server;
        this.logger = logger;
        main = this;
        proxyServer = server;
    }

    public static OphanimVelocity get() {
        return main;
    }

    public static ProxyServer server() {
        return proxyServer;
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onProxyInitialization(ProxyInitializeEvent event) {
        initialize();
    }

    @PlatformInitialize(provider = VelocityPlatformProvider.class)
    public void initialize() {
        try {
            VelocityWeavingBootstrap.enable(this);
        } catch (Exception exception) {
            logger.error("Failed to bootstrap Ophanim Velocity weaving", exception);
        }
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        shutdown();
    }

    @PlatformShutdown
    public void shutdown() {
        try {
            VelocityWeavingBootstrap.disable(this);
        } catch (Exception exception) {
            logger.error("Failed to shutdown Ophanim", exception);
        }
    }

    public ProxyServer proxy() {
        return server;
    }
}
