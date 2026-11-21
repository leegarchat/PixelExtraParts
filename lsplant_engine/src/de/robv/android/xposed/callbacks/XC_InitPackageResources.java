package de.robv.android.xposed.callbacks;

import android.content.res.XResources;

import de.robv.android.xposed.IXposedHookInitPackageResources;

/**
 * Resource-hook entry (LSPosed shape). Legacy modules (e.g.
 * PixelLauncherEnhanced) reference
 * {@code XC_InitPackageResources$InitPackageResourcesParam} as the
 * parameter type of {@code IXposedHookInitPackageResources};
 * implementing the interface here makes {@code instanceof} checks
 * (and host auto-dispatch) see plain {@code XC_InitPackageResources}
 * subclasses too.
 */
public abstract class XC_InitPackageResources extends XCallback
        implements IXposedHookInitPackageResources {
    public XC_InitPackageResources() {
        super();
    }

    public XC_InitPackageResources(int priority) {
        super(priority);
    }

    /**
     * Wraps information about the resources being initialized.
     */
    public static final class InitPackageResourcesParam extends XCallback.Param {
        public InitPackageResourcesParam(
                de.robv.android.xposed.XposedBridge.CopyOnWriteSortedSet<XC_InitPackageResources> callbacks) {
            super(callbacks);
        }

        /**
         * Host extension: lets the host build the param directly
         * (the upstream callback-set constructor is framework-only).
         */
        public InitPackageResourcesParam() {
            super();
        }

        /** Package whose resources are being initialized. */
        public String packageName;

        /** The target's resources (supports replacements). */
        public XResources res;
    }

    @Override
    protected void call(Param param) throws Throwable {
        if (param instanceof InitPackageResourcesParam)
            handleInitPackageResources((InitPackageResourcesParam) param);
    }
}
