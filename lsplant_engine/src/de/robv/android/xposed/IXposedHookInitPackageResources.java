package de.robv.android.xposed;

/**
 * Classic resource-hook entry (top-level location, as legacy modules
 * reference it: {@code de.robv.android.xposed.IXposedHookInitPackageResources}).
 * The parameter type is LSPosed's
 * {@code callbacks.XC_InitPackageResources.InitPackageResourcesParam} —
 * that is what shipping modules link against; a nested param type here
 * would mismatch their bytecode (AbstractMethodError).
 * The host invokes it right after {@code handleLoadPackage} with the
 * target's live Resources.
 */
public interface IXposedHookInitPackageResources extends IXposedMod {
    void handleInitPackageResources(
            de.robv.android.xposed.callbacks.XC_InitPackageResources.InitPackageResourcesParam resparam)
            throws Throwable;
}
