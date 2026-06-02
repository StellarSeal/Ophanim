package me.stella.common.injectors.weave.model;

import me.stella.common.injectors.weave.annotation.values.SmartPolicy;

public record TargetSelector(
        String declaredClassName,
        String internalName,
        boolean smart,
        SmartPolicy smartPolicy
) {

    public boolean exactOnly() {
        return !smart || smartPolicy == SmartPolicy.EXACT_ONLY;
    }

    public String binaryName() {
        return internalName.replace('/', '.');
    }
}
