package org.pixel.customparts.core;

import android.content.Context;
import android.content.res.Resources;
import android.provider.Settings;

/**
 * TEMPORARY kill-switch for Xposed/LSPosed/Vector APK-module support.
 *
 * Single source of truth: every APK-module entry point checks
 * {@link #isEnabled(Context)} and bails out early when it is false.
 * Nothing is deleted — all module code stays in the tree, only bypassed.
 *
 * The flag is published to Settings.Global
 * ({@code pixel_addon_apk_modules_enabled}) by the app boot receiver from
 * {@code res/values/experimental_flags.xml} ({@code exp_apk_modules_manager}),
 * so tests can flip it live via {@code settings put global} (the XML
 * default wins again on next boot). When the Settings key is absent
 * (e.g. engine runs before first boot sync), the XML value is read
 * directly as a fallback. Any failure degrades to {@code false}.
 *
 * Gated entry points:
 *  1. UI — AddonManagerScreen "APK modules" tab (scan + TabRow + content).
 *  2. Engine — HookEntry.init module dispatch (Xposed + Legacy hosts).
 *  3. Engine init — XposedModuleHost / LegacyModuleHost scans dispatches.
 *  4. Threads — ActivityThread weave patch, system_server branch
 *     (reads the same Settings key at runtime; framework cannot
 *     reference this class).
 */
public final class ApkModulesGate {
    private ApkModulesGate() {
    }

    /** Settings.Global key published by the app boot receiver. */
    public static final String ENABLED_SETTING = "pixel_addon_apk_modules_enabled";

    /**
     * Ephemeral system property set before apps/SystemUI start when a
     * foreign Xposed framework (Vector/LSPosed Magisk module) is active.
     * Reset every boot (0 = absent/standalone). Written by a future init
     * detector; until then the manager publishes the Settings mirror below.
     */
    public static final String EXTERNAL_XPOSED_SYS_PROP =
            "sys.pixelparts.external_xposed";

    /**
     * Settings.Global mirror of the external-framework flag, published by
     * the manager (system_app) at boot: it can see installed manager
     * packages via PackageManager (QUERY_ALL_PACKAGES) without touching
     * /data/adb (adb_data_file is adbd-only under SELinux — no app/init
     * domain may read it, so a file-based detector would need a core
     * sepolicy change; the package-based detector needs none).
     */
    public static final String EXTERNAL_XPOSED_SETTING =
            "pixel_addon_external_xposed_active";

    /** Live override for tests: `settings put global pixel_addon_external_xposed_active 1`. */
    public static final String SAFE_MODE_SETTING = "pixel_addon_safe_mode";

    /**
     * Manual parasitic-Vector override (PR2b Step 6): live-toggled from the
     * APK tab when no LSPosed/Vector manager APK is installed
     * ({@code 0}/{@code 1}). Checked alongside the sysprop and the
     * manager-published mirror.
     */
    public static final String EXTERNAL_XPOSED_MANUAL_SETTING =
            "pixel_addon_external_xposed_manual";

    /**
     * True when a foreign Xposed framework (Vector/LSPosed) owns APK-module
     * dispatch in this process or system-wide. Sources, in order:
     * sysprop (init detector) → Settings.Global mirror (manager boot
     * scan / live override) → known LSPosed-family manager packages
     * visible to the caller.
     */
    public static boolean isExternalXposedActive(Context context) {
        // 1. Ephemeral sysprop (init detector, when present).
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method getBoolean = sp.getDeclaredMethod(
                    "getBoolean", String.class, boolean.class);
            if ((Boolean) getBoolean.invoke(null, EXTERNAL_XPOSED_SYS_PROP, false)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        // 2. Settings.Global mirror (manager boot scan / live override)
        // + manual parasitic-Vector toggle (Step 6).
        try {
            if (context != null && (Settings.Global.getInt(
                    context.getContentResolver(), EXTERNAL_XPOSED_SETTING, 0) == 1
                    || Settings.Global.getInt(
                    context.getContentResolver(), EXTERNAL_XPOSED_MANUAL_SETTING, 0) == 1)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        // 3. Installed manager packages (needs QUERY_ALL_PACKAGES — the
        // manager has it; injected targets may not, then this is a no-op).
        try {
            if (context != null) {
                android.content.pm.PackageManager pm = context.getPackageManager();
                for (String pkg : KNOWN_EXTERNAL_MANAGERS) {
                    try {
                        pm.getApplicationInfo(pkg, 0);
                        return true;
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Known LSPosed-family manager package ids. The exact Vector manager id
     * is TBD on the Pixel 8 (test checklist) — this list is additive and
     * safe: a hit only disables OUR APK host (Vector owns dispatch then).
     */
    private static final String[] KNOWN_EXTERNAL_MANAGERS = {
            "org.lsposed.manager",
            "org.lspd.manager",
            "com.android.lsposed.manager",
            "io.github.lsposed.manager",
    };

    /**
     * Reads the Settings key first (live test toggling), falls back to the
     * XML default when the key was never published.
     *
     * <p>Priority (PR1 consensus): safe_mode → external_xposed → enabled.
     */
    public static boolean isEnabled(Context context) {
        if (isSafeMode(context)) {
            return false;
        }
        if (isExternalXposedActive(context)) {
            return false;
        }
        return isManagerEnabled(context);
    }

    /** Safe-mode half of {@link #isEnabled}: global kill-switch, any track. */
    public static boolean isSafeMode(Context context) {
        try {
            if (context != null && Settings.Global.getInt(
                    context.getContentResolver(), SAFE_MODE_SETTING, 0) == 1) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Manager half of {@link #isEnabled}: the APK-manager kill-switch
     * (Settings key, XML fallback) WITHOUT the foreign-framework check.
     * UI uses this for tab visibility so the manual Vector handoff toggle
     * stays reachable while the handoff is active (otherwise enabling it
     * hides its own tab — a one-way trap needing `settings` CLI to undo).
     */
    public static boolean isManagerEnabled(Context context) {
        if (isSafeMode(context)) {
            return false;
        }
        try {
            int v = Settings.Global.getInt(
                    context.getContentResolver(), ENABLED_SETTING, -1);
            if (v != -1) return v != 0;
        } catch (Throwable ignored) {
        }
        return readXmlFlag(context);
    }

    private static boolean readXmlFlag(Context context) {
        try {
            Context moduleCtx = context;
            try {
                moduleCtx = context.createPackageContext(
                        "org.pixel.customparts", Context.CONTEXT_IGNORE_SECURITY);
            } catch (Throwable ignored) {
            }
            if (moduleCtx == null) moduleCtx = context;
            Resources res = moduleCtx.getResources();
            int id = res.getIdentifier("exp_apk_modules_manager", "bool",
                    "org.pixel.customparts");
            if (id != 0) return res.getBoolean(id);
        } catch (Throwable ignored) {
        }
        return false;
    }
}
