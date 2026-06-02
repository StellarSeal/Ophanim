package me.stella.common.injectors.weave.verify;

import me.stella.common.injectors.weave.transform.TransformFailure;
import org.objectweb.asm.ClassReader;

public final class BytecodeVerifier {

    public void verifyReadable(byte[] classBytes) throws TransformFailure {
        try {
            new ClassReader(classBytes);
        } catch (RuntimeException exception) {
            throw new TransformFailure("Transformed class bytes are not readable by ASM", exception);
        }
    }
}
