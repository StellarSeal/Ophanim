package me.stella.common.injectors.weave.transform;

public record TransformResult(byte[] bytes, boolean transformed, TransformDiagnostics diagnostics) {

    public static TransformResult unchanged(TransformDiagnostics diagnostics) {
        return new TransformResult(null, false, diagnostics);
    }
}
