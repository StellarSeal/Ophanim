package me.stella.common.injectors.weave.model;

import java.util.List;

public record HookMethod(
        String ownerInternalName,
        String name,
        String descriptor,
        String returnDescriptor,
        List<CaptureSpec> captures
) {

    public HookMethod {
        captures = List.copyOf(captures);
    }

    public boolean returnsValue() {
        return !"V".equals(returnDescriptor);
    }
}
