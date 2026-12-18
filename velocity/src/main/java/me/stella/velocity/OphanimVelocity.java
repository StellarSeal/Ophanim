package me.stella.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleInvoker;
import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.injectors.annotations.PlatformShutdown;
import me.stella.velocity.platform.VelocityPlatformProvider;
import org.slf4j.Logger;

import java.nio.file.Path;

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
    private static volatile Path dataDirectory;

    private final ProxyServer server;
    private final Logger logger;

    @Inject
    public OphanimVelocity(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        main = this;
        proxyServer = server;
        OphanimVelocity.dataDirectory = dataDirectory;
    }

    public static OphanimVelocity get() {
        return main;
    }

    public static Path dataDirectory() {
        return dataDirectory;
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
            PlatformLifecycleInvoker.initialize(this, "initialize");
        } catch (Exception exception) {
            logger.error("Failed to start Ophanim", exception);
        }
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        shutdown();
    }

    @PlatformShutdown
    public void shutdown() {
        try {
            PlatformLifecycleInvoker.shutdown(this, "shutdown");
        } catch (Exception exception) {
            logger.error("Failed to shutdown Ophanim", exception);
        }
    }

    public Logger logger() {
        return logger;
    }

    public ProxyServer proxy() {
        return server;
    }
}
