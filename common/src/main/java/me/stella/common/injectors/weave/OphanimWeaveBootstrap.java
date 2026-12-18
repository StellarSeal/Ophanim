package me.stella.common.injectors.weave;

import me.stella.common.bootstrap.OphanimLoader;
import me.stella.common.injectors.weave.model.PatchDefinition;
import me.stella.common.injectors.weave.model.PatchRegistry;
import me.stella.common.injectors.weave.model.PatchValidationResult;
import me.stella.common.injectors.weave.resolve.PlatformTargetRecognizer;
import me.stella.common.injectors.weave.runtime.OphanimBridge;
import me.stella.common.injectors.weave.runtime.TransformedClassRegistry;
import me.stella.common.injectors.weave.transform.OphanimClassFileTransformer;
import me.stella.common.injectors.weave.transform.OphanimWeaveEngine;
import me.stella.common.utility.MutableReference;
import me.stella.common.injectors.weave.verify.PatchValidator;
import net.bytebuddy.agent.ByteBuddyAgent;

import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class OphanimWeaveBootstrap {

    public static final MutableReference<OphanimWeaveBootstrap> SELF = MutableReference.empty();

    private final Logger logger;
    private final TransformedClassRegistry transformedClassRegistry = new TransformedClassRegistry();
    private Instrumentation instrumentation;
    private OphanimClassFileTransformer transformer;

    public OphanimWeaveBootstrap() {
        this(OphanimLoader.logger());
    }

    public OphanimWeaveBootstrap(Logger logger) {
        this.logger = logger;
    }

    public synchronized boolean enable(PatchRegistry registry, List<PlatformTargetRecognizer> recognizers) {
        if (transformer != null) {
            return true;
        }

        Collection<PatchDefinition> patches = registry.patches();
        PatchValidationResult validation = new PatchValidator().validate(patches);
        for (String warning : validation.warnings()) {
            logger.warning(warning);
        }
        if (!validation.valid()) {
            for (String error : validation.errors()) {
                logger.severe(error);
            }
            return false;
        }

        OphanimBridge.initialize();
        instrumentation = findInstrumentation();
        if (instrumentation == null) {
            logger.warning("Ophanim runtime weaving unavailable; dynamic instrumentation is not installed");
            return false;
        }

        OphanimWeaveEngine engine = new OphanimWeaveEngine(patches, recognizers, transformedClassRegistry);
        transformer = new OphanimClassFileTransformer(engine, logger);
        boolean canRetransform = instrumentation.isRetransformClassesSupported();
        instrumentation.addTransformer(transformer, canRetransform);
        if (canRetransform) {
            retransformLoadedTargets(engine);
        } else {
            logger.warning("Ophanim runtime weaving installed without class retransformation support");
        }
        SELF.set(this);
        return true;
    }

    public synchronized void disable() {
        if (instrumentation != null && transformer != null) {
            instrumentation.removeTransformer(transformer);
        }
        transformer = null;
        transformedClassRegistry.clear();
        SELF.clear();
    }
    
    private Instrumentation findInstrumentation() {
        try {
            return ByteBuddyAgent.getInstrumentation();
        } catch (IllegalStateException ignored) {
            try {
                return ByteBuddyAgent.install();
            } catch (Throwable throwable) {
                logger.log(Level.WARNING, "Dynamic instrumentation attach failed", throwable);
                return null;
            }
        }
    }

    private void retransformLoadedTargets(OphanimWeaveEngine engine) {
        List<Class<?>> targets = new ArrayList<>();
        for (Class<?> loaded : instrumentation.getAllLoadedClasses()) {
            if (instrumentation.isModifiableClass(loaded) && engine.mayTransformLoadedClass(loaded)) {
                targets.add(loaded);
            }
        }
        if (targets.isEmpty()) {
            return;
        }
        try {
            instrumentation.retransformClasses(targets.toArray(Class[]::new));
        } catch (Exception exception) {
            logger.log(Level.WARNING, "Ophanim failed to retransform loaded weave targets", exception);
        }
    }
}
