package me.stella.common.injectors.weave.transform;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.security.ProtectionDomain;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class OphanimClassFileTransformer implements ClassFileTransformer {

    private final OphanimWeaveEngine engine;
    private final Logger logger;

    public OphanimClassFileTransformer(OphanimWeaveEngine engine, Logger logger) {
        this.engine = engine;
        this.logger = logger;
    }

    @Override
    public byte[] transform(
            Module module,
            ClassLoader loader,
            String className,
            Class<?> classBeingRedefined,
            ProtectionDomain protectionDomain,
            byte[] classfileBuffer
    ) throws IllegalClassFormatException {
        if (className == null || classfileBuffer == null) {
            return null;
        }

        try {
            TransformResult result = engine.transform(loader, className, classfileBuffer);
            if (result.transformed() && !result.diagnostics().empty()) {
                logger.info(result.diagnostics().toString());
            }
            return result.transformed() ? result.bytes() : null;
        } catch (TransformFailure failure) {
            logger.log(Level.SEVERE, "Ophanim weave transform failed for " + className, failure);
            throw new IllegalClassFormatException(failure.getMessage());
        } catch (Throwable throwable) {
            logger.log(Level.SEVERE, "Unexpected Ophanim weave transform failure for " + className, throwable);
            IllegalClassFormatException exception = new IllegalClassFormatException(throwable.getMessage());
            exception.initCause(throwable);
            throw exception;
        }
    }
}
