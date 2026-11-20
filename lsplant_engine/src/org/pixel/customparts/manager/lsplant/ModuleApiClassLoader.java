package org.pixel.customparts.manager.lsplant;

/**
 * PR2a: filtering parent for APK-module {@code DexClassLoader}s (closes H5).
 *
 * <p>Parent-first delegation used to leak the target app's classes into
 * modules (its own obfuscated/older {@code kotlin.*}, {@code androidx.*},
 * {@code gson}, DexKit …) → {@code NoSuchMethodError}/{@code ClassCastException}.
 * This loader sits between the module DEX and the platform:
 *
 * <ul>
 *   <li>parent = {@code Object.class.getClassLoader()} — the pure
 *       {@code BootClassLoader} ({@code java.*}, {@code android.*},
 *       {@code dalvik.*} only, no app classes, no engine classes);
 *   <li>whitelisted Xposed/libXposed API + resource-shim packages delegate
 *       to the engine loader ({@code ModuleApiClassLoader.class.getClassLoader()},
 *       i.e. whoever loaded {@code LsplantInject.jar}), so module entry
 *       classes link against the SAME {@code XposedModuleInterface}/
 *       {@code IXposedHookZygoteInit} {@code Class} objects the hosts check
 *       {@code instanceof} against;
 *   <li>everything else throws {@code ClassNotFoundException}, forcing the
 *       module {@code DexClassLoader} to serve its own bundled classes from
 *       its APK (own Kotlin/AndroidX/DexKit versions).
 * </ul>
 *
 * <p>The target app's loader is NEVER a parent here; module code reaches
 * app classes exclusively through {@code param.getClassLoader()} /
 * {@code lpparam.classLoader} passed into the callbacks (H5 contract).
 */
public final class ModuleApiClassLoader extends ClassLoader {

    private static volatile ModuleApiClassLoader instance;

    /** Engine loader: whoever loaded this class (LsplantInject.jar). */
    private final ClassLoader engineLoader;

    private ModuleApiClassLoader() {
        // Pure boot parent: no app classes, no engine classes of our own —
        // both are wired explicitly below.
        super(Object.class.getClassLoader());
        ClassLoader engine = ModuleApiClassLoader.class.getClassLoader();
        engineLoader = engine != null ? engine : Object.class.getClassLoader();
    }

    public static ModuleApiClassLoader getInstance() {
        ModuleApiClassLoader local = instance;
        if (local == null) {
            synchronized (ModuleApiClassLoader.class) {
                local = instance;
                if (local == null) {
                    local = new ModuleApiClassLoader();
                    instance = local;
                }
            }
        }
        return local;
    }

    private static boolean isApiClass(String name) {
        return name.startsWith("de.robv.android.xposed.")
                || name.startsWith("io.github.libxposed.api.")
                || name.equals("android.content.res.XModuleResources")
                || name.equals("android.content.res.XResources")
                || name.equals("android.content.res.XResForwarder");
    }

    @Override
    protected synchronized Class<?> loadClass(String name, boolean resolve)
            throws ClassNotFoundException {
        // Fast path: already loaded here.
        Class<?> loaded = findLoadedClass(name);
        if (loaded != null) {
            if (resolve) resolveClass(loaded);
            return loaded;
        }
        // API surface: the engine's Class objects (instanceof-compatible
        // with the hosts). Boot delegation first would CNFE anyway, since
        // the platform has no such classes.
        if (isApiClass(name)) {
            Class<?> api = Class.forName(name, false, engineLoader);
            if (resolve) resolveClass(api);
            return api;
        }
        // Platform classes via the boot parent; app/module classes are NOT
        // ours — CNFE pushes the child DexClassLoader to its own APK.
        return super.loadClass(name, resolve);
    }
}
