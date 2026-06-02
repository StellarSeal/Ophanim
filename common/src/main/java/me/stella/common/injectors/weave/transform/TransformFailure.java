package me.stella.common.injectors.weave.transform;

public class TransformFailure extends Exception {

    public TransformFailure(String message) {
        super(message);
    }

    public TransformFailure(String message, Throwable cause) {
        super(message, cause);
    }
}
