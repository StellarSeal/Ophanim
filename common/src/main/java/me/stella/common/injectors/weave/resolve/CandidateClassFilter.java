package me.stella.common.injectors.weave.resolve;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.lang.reflect.Modifier;

public final class CandidateClassFilter {

    public boolean accept(Class<?> candidate) {
        if (candidate == null
                || candidate.isArray()
                || candidate.isPrimitive()
                || candidate.isAnnotation()
                || candidate.isSynthetic()
                || candidate.isAnonymousClass()
                || candidate.isLocalClass()
                || candidate.isInterface()) {
            return false;
        }
        return !Modifier.isAbstract(candidate.getModifiers());
    }

    public boolean accept(ClassNode candidate) {
        if ((candidate.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT | Opcodes.ACC_ANNOTATION)) != 0) {
            return false;
        }
        return !candidate.name.contains("$$Lambda$") && !candidate.name.contains("$Lambda$");
    }
}
