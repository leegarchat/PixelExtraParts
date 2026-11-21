package io.github.libxposed.api.error;

/**
 * Thrown when a hook operation fails due to a framework internal error
 * (mirrors upstream {@code libxposed-api}).
 */
public class HookFailedError extends XposedFrameworkError {
    public HookFailedError() {
        super();
    }

    public HookFailedError(String message) {
        super(message);
    }

    public HookFailedError(String message, Throwable cause) {
        super(message, cause);
    }
}
