package org.pixel.customparts.addon.biometricfaceicon;

import android.content.ContentResolver;
import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;

import io.github.libxposed.api.ExceptionMode;
import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Method;

/**
 * BiometricPrompt face tweaks through the modern API-102 surface only.
 *
 * <p>Two hooks, both installed unconditionally and gated by live Settings
 * reads (throttled to 1/s), so the switch/slider apply without a SystemUI
 * restart. Everything is a pass-through when the switches are off:
 *
 * <ul>
 *   <li>icon: {@code ConstraintSet.constrainWidth/Height} for
 *   {@code R.id.biometric_icon} remaps the 68dp face size to
 *   68dp x scale (100 = stock face, ~176 = fingerprint area).</li>
 *   <li>panel: {@code PromptSizeKt.isSmall} forced false turns the short
 *   SMALL face sheet into the taller MEDIUM one (same as fingerprint).</li>
 * </ul>
 *
 * <p>No ViewModel getters are touched: GMS SystemUI ships R8-optimized with
 * the trivial getters (and R classes) stripped, so only platform/androidx
 * methods and resource ids (via {@code Resources}, never {@code R.*}) are
 * used — device-proof.
 */
public final class FaceIconSizeHook {
    private static final String TAG = "BiometricFaceIcon";

    static final String KEY_ENABLE = "biometric_face_icon_enable";
    static final String KEY_SCALE = "biometric_face_icon_scale";
    static final String KEY_PANEL_ENABLE = "biometric_face_panel_enable";
    static final String KEY_TAP_SKIP = "biometric_face_tap_to_fingerprint";

    private static final String SIZE_KT_CLASS =
            "com.android.systemui.biometrics.ui.PromptSizeKt";
    private static final String SIZE_CLASS = "com.android.systemui.biometrics.ui.PromptSize";
    private static final String CS_CLASS = "androidx.constraintlayout.widget.ConstraintSet";

    private static volatile Context appCtx;

    private FaceIconSizeHook() {
    }

    static void init(Context context) {
        try {
            appCtx = context.getApplicationContext() != null
                    ? context.getApplicationContext() : context;
        } catch (Throwable ignored) {
        }
    }

    // ---- live settings (throttled) ----

    private static final class Flags {
        boolean icon;
        boolean panel;
        boolean tapSkip;
        int scale = 100;
    }

    private static volatile Flags cachedFlags = new Flags();
    private static volatile long lastFlagsRead;

    private static Flags live() {
        long now = SystemClock.elapsedRealtime();
        if (lastFlagsRead != 0 && now - lastFlagsRead < 1000) {
            return cachedFlags;
        }
        Flags f = new Flags();
        try {
            ContentResolver cr = appCtx.getContentResolver();
            f.icon = Settings.Global.getInt(cr, KEY_ENABLE, 0) != 0;
            f.panel = Settings.Global.getInt(cr, KEY_PANEL_ENABLE, 0) != 0;
            f.tapSkip = Settings.Global.getInt(cr, KEY_TAP_SKIP, 0) != 0;
            f.scale = clamp(Settings.Global.getInt(cr, KEY_SCALE, 100), 50, 250);
        } catch (Throwable ignored) {
        }
        cachedFlags = f;
        lastFlagsRead = now;
        return f;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---- icon size (face 68dp x scale) ----

    static void hookIconPath(XposedInterface api, ClassLoader cl,
            int iconId, int facePx) {
        try {
            final Class<?> csClass = Class.forName(CS_CLASS, false, cl);
            if (facePx <= 0 || iconId == 0) {
                android.util.Log.w(TAG, "icon dims unresolved, skipping");
                return;
            }
            final Method cw = csClass.getDeclaredMethod("constrainWidth", int.class, int.class);
            final Method ch = csClass.getDeclaredMethod("constrainHeight", int.class, int.class);
            api.hook(cw).setId("face-icon-constrain-width")
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(ExceptionMode.DEFAULT)
                    .intercept(chain -> remapIcon(chain, iconId, facePx));
            api.hook(ch).setId("face-icon-constrain-height")
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(ExceptionMode.DEFAULT)
                    .intercept(chain -> remapIcon(chain, iconId, facePx));
            android.util.Log.i(TAG, "icon hooks installed");
        } catch (Throwable t) {
            android.util.Log.w(TAG, "icon hooks unavailable", t);
        }
    }

    private static Object remapIcon(XposedInterface.Chain chain, int iconId,
            int facePx) throws Throwable {
        boolean match = false;
        try {
            Object a0 = chain.getArg(0);
            Object a1 = chain.getArg(1);
            match = a0 instanceof Integer && a1 instanceof Integer
                    && ((Integer) a0) == iconId && ((Integer) a1) == facePx;
        } catch (Throwable ignored) {
        }
        Flags f = match ? live() : null;
        if (!match || !f.icon) {
            return chain.proceed();
        }
        try {
            // Scale is relative to the STOCK face size: 100 = stock,
            // ~176 = fingerprint area on this device.
            int out = facePx * f.scale / 100;
            return chain.proceed(new Object[]{chain.getArg(0), out});
        } catch (Throwable ignored) {
            return chain.proceed();
        }
    }

    // ---- sheet size (SMALL -> MEDIUM via PromptSizeKt.isSmall) ----

    static void hookPanelSize(XposedInterface api, ClassLoader cl) {
        try {
            final Class<?> kt = Class.forName(SIZE_KT_CLASS, false, cl);
            Method isSmall = null;
            for (Method m : kt.getDeclaredMethods()) {
                if (m.getName().equals("isSmall") && m.getParameterCount() == 1) {
                    isSmall = m;
                    break;
                }
            }
            if (isSmall == null) {
                android.util.Log.i(TAG, "PromptSizeKt.isSmall not present, skipped");
                return;
            }
            final Class<?> sizeClass = Class.forName(SIZE_CLASS, false, cl);
            final Object small = sizeClass.getDeclaredField("SMALL").get(null);
            api.hook(isSmall)
                    .setId("face-panel-not-small")
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(ExceptionMode.DEFAULT)
                    .intercept(chain -> {
                        Flags f = live();
                        if (!f.panel) {
                            try {
                                return chain.proceed();
                            } catch (Throwable t) {
                                throw new RuntimeException(t);
                            }
                        }
                        Object arg;
                        try {
                            arg = chain.getArg(0);
                        } catch (Throwable t) {
                            throw new RuntimeException(t);
                        }
                        if (arg == small) {
                            return false;
                        }
                        try {
                            return chain.proceed();
                        } catch (Throwable t) {
                            throw new RuntimeException(t);
                        }
                    });
            android.util.Log.i(TAG, "panel size hook installed (isSmall)");
        } catch (Throwable t) {
            android.util.Log.w(TAG, "panel size hook unavailable: " + t);
        }
    }

    // ---- tap face icon -> skip face timer, start fingerprint ----

    static void hookTapToFingerprint(XposedInterface api, ClassLoader cl) {
        // Prompt windows surface in WindowManagerGlobal.addView. The
        // container view holds the PromptViewModel in a field (field names
        // survive R8); find it by the start-method signature. This path is
        // obfuscation-proof, unlike a direct PromptIconViewBinder.bind hook
        // (R8 renames that class on GMS builds).
        try {
            final Class<?> wmg = Class.forName("android.view.WindowManagerGlobal", false, null);
            for (Method m : wmg.getDeclaredMethods()) {
                if (!m.getName().equals("addView")) {
                    continue;
                }
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length == 0 || !android.view.View.class.isAssignableFrom(ps[0])) {
                    continue;
                }
                final Method addView = m;
                api.hook(addView)
                        .setId("face-tap-win-" + ps.length)
                        .setPriority(XposedInterface.PRIORITY_DEFAULT)
                        .setExceptionMode(ExceptionMode.DEFAULT)
                        .intercept(chain -> {
                            Object result;
                            try {
                                result = chain.proceed();
                            } catch (Throwable t) {
                                throw new RuntimeException(t);
                            }
                            try {
                                if (live().tapSkip) {
                                    Object added = chain.getArg(0);
                                    attachTapSkipFromWindow(added);
                                }
                            } catch (Throwable ignored) {
                            }
                            return result;
                        });
            }
            android.util.Log.i(TAG, "tap-to-fingerprint window fallback installed");
        } catch (Throwable t) {
            android.util.Log.w(TAG, "tap window hook failed", t);
        }
    }

    private static int tapOverlayId;

    private static void attachTapSkip(Object icon, Object vm, int iconId) {
        try {
            if (!(icon instanceof View) || vm == null || iconId == 0) {
                return;
            }
            final View iconView = (View) icon;
            android.view.ViewParent pp = iconView.getParent();
            if (!(pp instanceof ViewGroup)
                    || !pp.getClass().getName().contains("ConstraintLayout")) {
                android.util.Log.i(TAG, "tap: icon parent not ConstraintLayout: "
                        + (pp == null ? "null" : pp.getClass().getName()));
                return;
            }
            final ViewGroup parent = (ViewGroup) pp;
            if (tapOverlayId != 0 && parent.findViewById(tapOverlayId) != null) {
                return;
            }
            if (tapOverlayId == 0) {
                tapOverlayId = (Integer) View.class.getMethod("generateViewId").invoke(null);
            }
            ClassLoader hostCl = appCtx.getClassLoader();
            Class<?> lpCl = Class.forName(
                    "androidx.constraintlayout.widget.ConstraintLayout$LayoutParams",
                    false, hostCl);
            Object lp = lpCl.getConstructor(int.class, int.class).newInstance(0, 0);
            setIntField(lp, "topToTop", iconId);
            setIntField(lp, "bottomToBottom", iconId);
            setIntField(lp, "startToStart", iconId);
            setIntField(lp, "endToEnd", iconId);
            final View tap = new View(appCtx);
            tap.setId(tapOverlayId);
            tap.setClickable(true);
            parent.addView(tap, (ViewGroup.LayoutParams) lp);
            final Object fVm = vm;
            tap.setOnClickListener(v -> {
                android.util.Log.i(TAG, "tap: overlay clicked, skipping face timer");
                try {
                    Method start = findStartMethod(fVm.getClass());
                    if (start != null) {
                        start.invoke(fVm, true);
                    } else {
                        android.util.Log.w(TAG, "tap skip: no start method");
                    }
                } catch (Throwable t) {
                    android.util.Log.w(TAG, "tap skip failed", t);
                }
            });
        } catch (Throwable t) {
            android.util.Log.w(TAG, "tap overlay failed", t);
        }
    }

    private static void setIntField(Object o, String name, int value) throws Exception {
        java.lang.reflect.Field f = o.getClass().getField(name);
        f.setInt(o, value);
    }

    private static void attachTapSkipFromWindow(Object added) {
        try {
            if (!(added instanceof ViewGroup)) {
                return;
            }
            ViewGroup root = (ViewGroup) added;
            int iconId = 0;
            int facePx = 0;
            try {
                android.content.res.Resources res =
                        appCtx.getResources();
                iconId = res.getIdentifier("biometric_icon", "id", "com.android.systemui");
            } catch (Throwable ignored) {
            }
            if (iconId == 0) {
                return;
            }
            View icon = root.findViewById(iconId);
            if (icon == null) {
                return;
            }
            // The container holds the PromptViewModel in a field (names
            // survive R8); locate it by the start-method signature.
            Object vm = findVmInTree(root);
            if (vm != null) {
                attachTapSkip(icon, vm, iconId);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Object findVmInTree(View root) {
        try {
            java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
            q.add(root);
            int seen = 0;
            while (!q.isEmpty() && seen < 400) {
                View v = q.poll();
                seen++;
                Object vm = vmFromHolder(v);
                if (vm != null) {
                    return vm;
                }
                if (v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++) {
                        q.add(g.getChildAt(i));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object vmFromHolder(Object holder) {
        try {
            Class<?> c = holder.getClass();
            while (c != null && c != Object.class) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    Class<?> t;
                    try {
                        t = f.getType();
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (t.isPrimitive() || t.getName().startsWith("java.")
                            || t.getName().startsWith("android.")
                            || t.getName().startsWith("kotlin.")) {
                        continue;
                    }
                    if (findStartMethod(t) != null) {
                        f.setAccessible(true);
                        Object vm = f.get(holder);
                        if (vm != null) {
                            return vm;
                        }
                    }
                }
                c = c.getSuperclass();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * ensureFingerprintHasStarted(boolean) by signature: single boolean
     * param, void return, fingerprint-ish name. Falls back to logging the
     * (boolean)->void candidates when R8 ate the name.
     */
    private static Method findStartMethod(Class<?> vmClass) {
        try {
            for (Method m : vmClass.getDeclaredMethods()) {
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length != 1 || ps[0] != boolean.class
                        || m.getReturnType() != void.class) {
                    continue;
                }
                if (m.getName().toLowerCase(java.util.Locale.US).contains("ingerprint")) {
                    m.setAccessible(true);
                    return m;
                }
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "tap skip search failed", t);
        }
        return null;
    }
}
