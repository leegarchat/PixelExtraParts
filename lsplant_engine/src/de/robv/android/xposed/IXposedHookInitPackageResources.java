package de.robv.android.xposed;

import de.robv.android.xposed.callbacks.XC_InitPackageResources;
import de.robv.android.xposed.callbacks.XC_InitPackageResources.InitPackageResourcesParam;

/**
 * Get notified when the resources for an app are initialized.
 * In {@link #handleInitPackageResources}, resource replacements can be
 * created via the {@code XResources} API.
 *
 * <p>This interface should be implemented by the module's main class.
 */
public interface IXposedHookInitPackageResources extends IXposedMod {
    /**
     * Called when resources for an app are being initialized.
     *
     * @param resparam Information about the resources.
     * @throws Throwable Everything the callback throws is caught and logged.
     */
    void handleInitPackageResources(InitPackageResourcesParam resparam) throws Throwable;

    /** @hide */
    final class Wrapper extends XC_InitPackageResources {
        private final IXposedHookInitPackageResources instance;

        public Wrapper(IXposedHookInitPackageResources instance) {
            this.instance = instance;
        }

        @Override
        public void handleInitPackageResources(InitPackageResourcesParam resparam)
                throws Throwable {
            instance.handleInitPackageResources(resparam);
        }
    }
}
