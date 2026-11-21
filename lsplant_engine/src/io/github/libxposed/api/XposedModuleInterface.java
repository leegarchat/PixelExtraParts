package io.github.libxposed.api;

import android.app.AppComponentFactory;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;

import java.util.List;

/**
 * Modern module lifecycle (API 101/102, mirrors upstream
 * {@code libxposed-api}; annotations omitted — same signatures).
 * Implemented by modules, driven by our host
 * ({@code XposedModuleHost} in manager.lsplant).
 *
 * <p>API-102 additions (hot reload) are present as types + default
 * methods; the host does not perform live hot reload yet (modules are
 * restarted), but modules linking against the 102 surface load and run.
 */
public interface XposedModuleInterface {

    /**
     * Wraps information about the process in which the module is loaded.
     */
    interface ModuleLoadedParam {
        /**
         * Host extension (not in upstream): the module's own class loader.
         * Kept for compatibility with modules built against our earlier API.
         */
        ClassLoader getClassLoader();

        /** The process name. */
        String getProcessName();

        /** True when running inside system_server (package "android"). */
        boolean isSystemServer();
    }

    /**
     * Wraps information about the package being loaded.
     */
    interface PackageLoadedParam {
        /** The package name of the current package. */
        String getPackageName();

        /** The {@code ApplicationInfo} of the current package. */
        ApplicationInfo getApplicationInfo();

        /** True if this is the first package loaded in the process. */
        boolean isFirstPackage();

        /**
         * The default class loader of the current package.
         *
         * <p>HOST NOTE: currently the same loader as passed to the callbacks
         * (a custom {@code AppComponentFactory} loader is not distinguished).
         */
        ClassLoader getDefaultClassLoader();

        /**
         * Host extension (not in upstream): the package's class loader,
         * identical to {@link #getDefaultClassLoader()} here. Kept for
         * compatibility with modules built against our earlier API.
         */
        ClassLoader getClassLoader();
    }

    /**
     * Wraps information about the package whose class loader is ready.
     *
     * <p>HOST NOTE: fires in the phase-1 (pre-Application) dispatch,
     * alongside {@code onPackageLoaded} — Vector/LSPosed parity, so that
     * modules defeating provider-attach guards have their hooks installed
     * before {@code installContentProviders}. Modules must not assume an
     * initialized Application here.
     */
    interface PackageReadyParam extends PackageLoadedParam {
        /**
         * The class loader of the current package. May differ from
         * {@link #getDefaultClassLoader()} with a custom factory.
         */
        @Override
        ClassLoader getClassLoader();

        /**
         * The {@code AppComponentFactory} of the current package.
         *
         * <p>HOST NOTE (staged): a default instance until the host wires
         * the real factory through.
         */
        AppComponentFactory getAppComponentFactory();
    }

    /** Params for {@link #onSystemServerStarting}. */
    interface SystemServerStartingParam {
        ClassLoader getClassLoader();
    }

    /**
     * Wraps information about the hot reloading event (API 102).
     */
    interface HotReloadingParam {
        /**
         * Data passed from the module app when triggering hot reload
         * (may be null).
         */
        Bundle getExtras();

        /**
         * Data to pass to the new code after hot reloading.
         */
        void setSavedInstanceState(Object outState);
    }

    /**
     * Wraps information about the hot reloaded event (API 102).
     */
    interface HotReloadedParam extends ModuleLoadedParam {
        /** Data passed from the module app when triggering hot reload. */
        Bundle getExtras();

        /** Data set via {@link HotReloadingParam#setSavedInstanceState}. */
        Object getSavedInstanceState();

        /**
         * Hook handles created by the previous generation of this module.
         */
        List<XposedInterface.HookHandle> getOldHookHandles();
    }

    /**
     * Called when a module generation is loaded into the target process.
     */
    default void onModuleLoaded(ModuleLoadedParam param) throws Throwable {
    }

    /**
     * Called when a package is loaded into the process (default class
     * loader ready, before {@code AppComponentFactory} instantiation).
     */
    default void onPackageLoaded(PackageLoadedParam param) throws Throwable {
    }

    /**
     * Called when the package class loader is ready.
     */
    default void onPackageReady(PackageReadyParam param) throws Throwable {
    }

    /**
     * Called when system server is ready to start critical services
     * (replaces the first package callbacks there).
     */
    default void onSystemServerStarting(SystemServerStartingParam param)
            throws Throwable {
    }

    /**
     * Called when the module is about to be reloaded (API 102).
     * Runs in <b>old</b> code. Return true to allow the reload.
     */
    default boolean onHotReloading(HotReloadingParam param) throws Throwable {
        return false;
    }

    /**
     * Called when the module has been reloaded (API 102).
     * Runs in <b>new</b> code. The default implementation unhooks all
     * old hooks.
     */
    default void onHotReloaded(HotReloadedParam param) throws Throwable {
        param.getOldHookHandles().forEach(XposedInterface.HookHandle::unhook);
    }
}
