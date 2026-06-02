package me.stella.common.injectors.weave.model;

public record MethodSelector(String name, String descriptor) {

    public boolean matches(String methodName, String methodDescriptor) {
        return name.equals(methodName) && descriptor.equals(methodDescriptor);
    }
}
