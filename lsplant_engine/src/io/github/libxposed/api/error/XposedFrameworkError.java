package io.github.libxposed.api.error;

/**
 * Base error for framework-side Xposed failures (mirrors upstream
 * {@code libxposed-api}).
 */
public class XposedFrameworkError extends Error {
    public XposedFrameworkError() {
        super();
    }

    public XposedFrameworkError(String message) {
        super(message);
    }

    public XposedFrameworkError(String message, Throwable cause) {
        super(message, cause);
    }
}
