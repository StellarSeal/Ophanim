package me.stella.common.metrics;

/** Normalizes executor class names so hidden and lambda classes yield a stable identity. */
public final class ExecutorNames {

    private static final String LAMBDA_MARKER = "$$Lambda";

    private ExecutorNames() {
    }

    /**
     * Strips the hidden-class suffix ({@code /0x...}) and the lambda suffix ({@code $$Lambda...}).
     * {@code a.B$$Lambda$14/0x0000000800c03000} becomes {@code a.B}. {@code null} becomes the empty string.
     */
    public static String normalize(String className) {
        if (className == null) {
            return "";
        }
        String name = className;
        int slash = name.indexOf('/');
        if (slash >= 0) {
            name = name.substring(0, slash);
        }
        int lambda = name.indexOf(LAMBDA_MARKER);
        if (lambda >= 0) {
            name = name.substring(0, lambda);
        }
        return name;
    }
}
