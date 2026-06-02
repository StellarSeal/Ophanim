package me.stella.common.injectors.weave.resolve;

public record ClassLoaderScope(ClassLoader primary) {

    public static ClassLoaderScope of(ClassLoader classLoader) {
        return new ClassLoaderScope(classLoader == null ? ClassLoader.getSystemClassLoader() : classLoader);
    }

    public Class<?> loadClass(String internalName) throws ClassNotFoundException {
        return Class.forName(internalName.replace('/', '.'), false, primary);
    }
}
