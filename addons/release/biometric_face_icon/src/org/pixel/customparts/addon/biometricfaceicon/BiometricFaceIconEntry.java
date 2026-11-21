package org.pixel.customparts.addon.biometricfaceicon;

import android.content.Context;

import org.pixel.customparts.core.IAddonHook;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * BiometricPrompt face tweaks (SystemUI only).
 *
 * <p>Hooks are written against the modern libxposed API 102 surface
 * ({@code io.github.libxposed.api}) served by our LSPlant engine — no
 * {@code de.robv.android.xposed} calls. All hooks install unconditionally
 * and gate on live Settings reads, so switches/sliders apply without a
 * SystemUI restart; everything is a pass-through when off. See
 * {@link FaceIconSizeHook}.
 */
public class BiometricFaceIconEntry implements IAddonHook {
    private static final String ADDON_ID = "biometric_face_icon";
    private static final Set<String> TARGETS;

    static {
        Set<String> targets = new HashSet<>();
        targets.add("com.android.systemui");
        TARGETS = Collections.unmodifiableSet(targets);
    }

    @Override
    public String getId() {
        return ADDON_ID;
    }

    @Override
    public String getName() {
        return "Biometric Face Icon Size";
    }

    @Override
    public String getAuthor() {
        return "PixelExtraParts";
    }

    @Override
    public String getDescription() {
        return "BiometricPrompt face icon and sheet tweaks.";
    }

    @Override
    public String getVersion() {
        return "1.1.0";
    }

    @Override
    public Set<String> getTargetPackages() {
        return TARGETS;
    }

    @Override
    public int getPriority() {
        return 60;
    }

    @Override
    public void handleLoadPackage(Context context, ClassLoader classLoader,
            String packageName) {
        if (!"com.android.systemui".equals(packageName)) {
            return;
        }
        FaceIconSizeHook.init(context);
        Context appContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        android.content.res.Resources res = appContext.getResources();
        // GMS SystemUI ships without R classes (R8 strips them): resolve
        // through Resources, not reflection on com.android.systemui.R$*.
        // Missing ids only disable the dependent hook, never the rest.
        int iconId = res.getIdentifier("biometric_icon", "id", packageName);
        int facePx = dimenPx(res, "biometric_dialog_face_icon_size");
        io.github.libxposed.api.XposedInterface api =
                new io.github.libxposed.api.XposedInterfaceWrapper();
        try {
            FaceIconSizeHook.hookIconPath(api, classLoader, iconId, facePx);
        } catch (Throwable t) {
            android.util.Log.e("BiometricFaceIcon", "icon hooks failed", t);
        }
        try {
            FaceIconSizeHook.hookPanelSize(api, classLoader);
        } catch (Throwable t) {
            android.util.Log.e("BiometricFaceIcon", "panel size hook failed", t);
        }
        try {
            FaceIconSizeHook.hookTapToFingerprint(api, classLoader);
        } catch (Throwable t) {
            android.util.Log.e("BiometricFaceIcon", "tap hook failed", t);
        }
    }

    private static int dimenPx(android.content.res.Resources res, String name) {
        try {
            int id = res.getIdentifier(name, "dimen", "com.android.systemui");
            if (id != 0) {
                return res.getDimensionPixelSize(id);
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }
}
