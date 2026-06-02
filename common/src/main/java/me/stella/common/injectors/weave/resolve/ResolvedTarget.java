package me.stella.common.injectors.weave.resolve;

public record ResolvedTarget(
        ClassLoader classLoader,
        String internalName,
        String reason,
        int confidence,
        ResolutionKind kind
) {
}
