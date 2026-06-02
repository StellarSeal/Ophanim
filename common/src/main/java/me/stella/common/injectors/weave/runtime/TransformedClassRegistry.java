package me.stella.common.injectors.weave.runtime;

import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;

public final class TransformedClassRegistry {

    private static final Object BOOTSTRAP_LOADER = new Object();

    private final WeakHashMap<Object, Set<String>> transformed = new WeakHashMap<>();

    public synchronized boolean markIfAbsent(ClassLoader classLoader, String internalName, String patchId) {
        Object loaderKey = classLoader == null ? BOOTSTRAP_LOADER : classLoader;
        Set<String> keys = transformed.computeIfAbsent(loaderKey, ignored -> new HashSet<>());
        return keys.add(internalName + '#' + patchId);
    }

    public synchronized boolean contains(ClassLoader classLoader, String internalName, String patchId) {
        Object loaderKey = classLoader == null ? BOOTSTRAP_LOADER : classLoader;
        Set<String> keys = transformed.get(loaderKey);
        return keys != null && keys.contains(internalName + '#' + patchId);
    }

    public synchronized void clear() {
        transformed.clear();
    }
}
