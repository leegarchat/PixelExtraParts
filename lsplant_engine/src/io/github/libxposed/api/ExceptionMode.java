package io.github.libxposed.api;

/**
 * Exception policy for a hook (API 100/101/102, matches upstream).
 *
 * <p>Kept as the canonical host-side mode. Newer upstream API revisions nest
 * an identical enum as {@code XposedInterface.ExceptionMode}; both spellings
 * are accepted by {@code HookBuilder} overloads (converted by name).
 * <ul>
 *   <li>{@link #DEFAULT} — follows the global mode (protective unless the
 *       module opts out); a throwing hooker is skipped with a log and the
 *       chain continues downstream (unless it already called
 *       {@code proceed()}).</li>
 *   <li>{@link #PROTECTIVE} — same as {@link #DEFAULT}.</li>
 *   <li>{@link #PASSTHROUGH} — hook exceptions propagate to the caller
 *       (recommended for debugging only).</li>
 * </ul>
 */
public enum ExceptionMode {
    DEFAULT,
    PROTECTIVE,
    PASSTHROUGH
}
