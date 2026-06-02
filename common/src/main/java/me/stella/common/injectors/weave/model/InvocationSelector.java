package me.stella.common.injectors.weave.model;

import me.stella.common.injectors.weave.annotation.values.InvokeKind;

public record InvocationSelector(
        String ownerInternalName,
        String name,
        String descriptor,
        InvokeKind invokeKind
) {
}
