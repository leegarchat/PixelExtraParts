package de.robv.android.xposed.callbacks;

/**
 * LSPosed-style resource-hook carrier. Legacy modules (e.g.
 * PixelLauncherEnhanced) reference
 * {@code XC_InitPackageResources$InitPackageResourcesParam} as the
 * parameter type of
 * {@code IXposedHookInitPackageResources#handleInitPackageResources} —
 * the classic nested-in-interface param does NOT match their bytecode
 * (AbstractMethodError). This is the type they link against.
 */
public abstract class XC_InitPackageResources extends XCallback {
    public XC_InitPackageResources() {
        super();
    }

    public XC_InitPackageResources(int priority) {
        super(priority);
    }

    protected void handleInitPackageResources(InitPackageResourcesParam resparam)
            throws Throwable {
    }

    public static class InitPackageResourcesParam extends XCallback.Param {
        public InitPackageResourcesParam() {
            super();
        }

        /** Package whose resources are being initialized. */
        public String packageName;

        /** The target's Resources instance. */
        public android.content.res.Resources res;
    }
}
