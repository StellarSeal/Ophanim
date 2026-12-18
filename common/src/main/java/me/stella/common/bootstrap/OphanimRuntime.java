package me.stella.common.bootstrap;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.scheduler.ResilientScheduler;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.common.utility.MutableReference;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Owns the lifecycle of everything Ophanim runs at runtime: platform metadata, the task dispatcher
 * (and through it the single {@link ResilientScheduler}), detected {@link RuntimeCapabilities}, and
 * the telemetry services. Started from the platform enable hook and stopped from the platform
 * disable hook; there are no JVM shutdown hooks.
 */
public final class OphanimRuntime {

    public static final MutableReference<OphanimRuntime> SELF = MutableReference.empty();

    public enum State { NEW, STARTED, STOPPED }

    /** A service owned by the runtime. Started in registration order, stopped in reverse. */
    public interface Service {
        void start(OphanimRuntime runtime) throws Exception;

        void stop() throws Exception;
    }

    private final OphanimPlatform platform;
    private final TaskDispatcher dispatcher;
    private final Logger logger;
    private final List<Service> services = new ArrayList<>();
    private final List<Service> startedServices = new ArrayList<>();
    // Volatile, not lock-guarded: stop() holds the monitor while draining, and draining tasks may read these.
    private volatile RuntimeCapabilities capabilities;
    private volatile State state = State.NEW;

    public OphanimRuntime(OphanimPlatform platform, TaskDispatcher dispatcher, Logger logger) {
        this.platform = Objects.requireNonNull(platform, "platform");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public synchronized void start() {
        if (state != State.NEW) {
            return;
        }
        capabilities = RuntimeCapabilities.detect();
        TaskDispatcher.SELF.set(dispatcher);
        SELF.set(this);
        state = State.STARTED;
        logger.info("Ophanim runtime started: platform=" + platform.platform() + " " + capabilities.toLogLine());
        startServices();
    }

    public synchronized void stop() {
        if (state == State.STOPPED) {
            return;
        }
        boolean wasStarted = state == State.STARTED;
        state = State.STOPPED;
        if (wasStarted) {
            stopServices();
        }
        try {
            dispatcher.close();
        } catch (Throwable throwable) {
            logger.log(Level.WARNING, "Failed to close task dispatcher", throwable);
        }
        if (TaskDispatcher.SELF.get() == dispatcher) {
            TaskDispatcher.SELF.clear();
        }
        if (SELF.get() == this) {
            SELF.clear();
        }
    }

    // Extension point (WP-C): register SessionLogManager and StatisticalDiagnosticService
    // here in order, e.g. services.add(new SessionLogService()). They receive this runtime in
    // start() and obtain scheduler()/dataDirectory() from it. stopServices() stops in reverse order.
    private void startServices() {
        for (Service service : services) {
            try {
                service.start(this);
                startedServices.add(service);
            } catch (Throwable throwable) {
                logger.log(Level.WARNING, "Failed to start Ophanim service " + service, throwable);
            }
        }
    }

    private void stopServices() {
        for (int i = startedServices.size() - 1; i >= 0; i--) {
            Service service = startedServices.get(i);
            try {
                service.stop();
            } catch (Throwable throwable) {
                logger.log(Level.WARNING, "Failed to stop Ophanim service " + service, throwable);
            }
        }
        startedServices.clear();
    }

    public State state() {
        return state;
    }

    public OphanimPlatform platform() {
        return platform;
    }

    public Path dataDirectory() {
        return platform.dataDirectory();
    }

    public TaskDispatcher dispatcher() {
        return dispatcher;
    }

    public ResilientScheduler scheduler() {
        return dispatcher.scheduler();
    }

    public RuntimeCapabilities capabilities() {
        return capabilities;
    }

    public Logger logger() {
        return logger;
    }
}
