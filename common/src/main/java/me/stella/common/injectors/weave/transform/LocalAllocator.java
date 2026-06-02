package me.stella.common.injectors.weave.transform;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.MethodNode;

public final class LocalAllocator {

    private final MethodNode method;
    private int nextLocal;

    public LocalAllocator(MethodNode method) {
        this.method = method;
        this.nextLocal = method.maxLocals;
    }

    public int allocate(Type type) {
        int local = nextLocal;
        nextLocal += type.getSize();
        method.maxLocals = Math.max(method.maxLocals, nextLocal);
        return local;
    }
}
