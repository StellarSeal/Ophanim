package me.stella.common.injectors.weave.model;

public record CaptureSpec(CaptureKind kind, int index, int ordinal, String descriptor) {

    public static CaptureSpec receiver(String descriptor) {
        return new CaptureSpec(CaptureKind.RECEIVER, -1, -1, descriptor);
    }

    public static CaptureSpec argument(int index, String descriptor) {
        return new CaptureSpec(CaptureKind.ARGUMENT, index, -1, descriptor);
    }

    public static CaptureSpec local(int index, int ordinal, String descriptor) {
        return new CaptureSpec(CaptureKind.LOCAL, index, ordinal, descriptor);
    }

    public static CaptureSpec beforeResult(String descriptor) {
        return new CaptureSpec(CaptureKind.BEFORE_RESULT, -1, -1, descriptor);
    }
}
