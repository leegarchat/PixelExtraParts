package io.github.libxposed.api;

import java.lang.reflect.Executable;
import java.lang.reflect.Member;

import de.robv.android.xposed.XposedBridge;
import org.pixel.customparts.manager.lsplant.LsplantBridge;

/**
 * Modern module base (API 100/101), empty default lifecycle.
 * Hooking is routed into our LSPlant backend via the legacy bridge.
 * Extends the host-capability surface, so a module instance doubles as
 * the API-100 {@code XposedInterface base} for modules that keep one.
 */
public abstract class XposedModule extends XposedInterfaceWrapper
        implements XposedInterface, XposedModuleInterface {

    private android.content.Context hostContext;
    private String hostModulePackage;

    public XposedModule() {
    }

    /**
     * API 100 constructor: the host passes its own interface impl plus the
     * loaded-param. Behavior is identical to the no-arg constructor — this
     * module IS the interface implementation (engine-backed); the
     * {@code base} reference is accepted for signature compatibility only.
     * The constructor itself never fires callbacks — the host still calls
     * {@code onModuleLoaded} explicitly afterwards.
     */
    public XposedModule(XposedInterface base,
            XposedModuleInterface.ModuleLoadedParam param) {
    }

    /** Called by the host before any callback. */
    public void attachHost(android.content.Context context, String modulePackage) {
        android.content.Context appCtx = null;
        try {
            if (context != null) appCtx = context.getApplicationContext();
        } catch (Throwable ignored) {
        }
        // In phase 1 (pre-Application) getApplicationContext() returns null
        // instead of throwing — keep the valid ContextImpl, never null it.
        this.hostContext = appCtx != null ? appCtx : context;
        this.hostModulePackage = modulePackage;
    }

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) throws Throwable {
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) throws Throwable {
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) throws Throwable {
    }

    @Override
    public void onSystemServerStarting(XposedModuleInterface.SystemServerStartingParam param)
            throws Throwable {
    }

    @Override
    public XposedInterface.HookBuilder hook(Executable executable) {
        return super.hook(executable);
    }

    @Override
    public XposedInterface.HookBuilder hook(Executable executable, int priority) {
        return super.hook(executable, priority);
    }

    @Override
    public android.content.pm.ApplicationInfo getModuleApplicationInfo() {
        if (hostContext == null) {
            throw new IllegalStateException("Module has no host context yet");
        }
        // Upstream contract: the MODULE's own ApplicationInfo (modules
        // compare it against PackageManager data to detect stale loads).
        // The previous build returned the *target's* info, which made
        // version checks always mismatch ("older build loaded, restart").
        if (hostModulePackage != null) {
            try {
                android.content.pm.ApplicationInfo ai = hostContext.getPackageManager()
                        .getApplicationInfo(hostModulePackage,
                                android.content.pm.PackageManager.GET_META_DATA);
                if (ai != null) return ai;
            } catch (Throwable ignored) {
            }
        }
        return hostContext.getApplicationInfo();
    }

    /**
     * Remote preferences of the module app, readable from a target process.
     * Backed by {@link org.pixel.customparts.manager.lsplant.RemotePrefs}
     * (shared files under /data/pixelparts/rprefs): the module's own
     * shared_prefs dir is unreadable from a target UID (SELinux), so a
     * plain cross-package read would silently return defaults there.
     * Both the module UI process and target processes see the same values.
     * Never returns null.
     */
    public android.content.SharedPreferences getRemotePreferences(String name) {
        try {
            if (hostModulePackage != null) {
                return org.pixel.customparts.manager.lsplant.RemotePrefs
                        .forModule(hostContext, hostModulePackage, name);
            }
        } catch (Throwable ignored) {
        }
        if (hostContext != null) {
            try {
                return org.pixel.customparts.manager.lsplant.RemotePrefs
                        .forModule(hostContext, hostContext.getPackageName(), name);
            } catch (Throwable ignored) {
            }
        }
        return emptyPreferences();
    }

    /** Empty read-only SharedPreferences stub (last-resort fallback). */
    static android.content.SharedPreferences emptyPreferences() {
        final android.content.SharedPreferences.Editor editProxy =
                (android.content.SharedPreferences.Editor) java.lang.reflect.Proxy
                        .newProxyInstance(XposedModule.class.getClassLoader(),
                                new Class<?>[] {
                                        android.content.SharedPreferences.Editor.class },
                                new java.lang.reflect.InvocationHandler() {
                                    @Override
                                    public Object invoke(Object proxy,
                                            java.lang.reflect.Method method,
                                            Object[] args) {
                                        Class<?> rt = method.getReturnType();
                                        if (rt == boolean.class) return true;
                                        if (rt == void.class) return null;
                                        return proxy;
                                    }
                                });
        return (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                XposedModule.class.getClassLoader(),
                new Class<?>[] { android.content.SharedPreferences.class },
                new java.lang.reflect.InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, java.lang.reflect.Method method,
                            Object[] args) {
                        String n = method.getName();
                        Class<?> rt = method.getReturnType();
                        if ("contains".equals(n)) return false;
                        if ("edit".equals(n)) return editProxy;
                        if ("getAll".equals(n))
                            return java.util.Collections.emptyMap();
                        if ("getStringSet".equals(n)) {
                            return (args != null && args.length > 1) ? args[1] : null;
                        }
                        if (args != null && args.length > 1) return args[1];
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0f;
                        return null;
                    }
                });
    }

    public void log(int priority, String tag, String message) {
        android.util.Log.println(priority, tag, message);
    }

    public void log(int priority, String tag, String message, Throwable throwable) {
        android.util.Log.println(priority, tag,
                message + "\n" + android.util.Log.getStackTraceString(throwable));
    }

    /**
     * Adapts modern {@link XposedInterface.Chain} to the shared recursive
     * dispatcher: {@code proceed()} continues at the next hook (or the
     * original), it never calls the backup directly — JAR, legacy and
     * modern hooks compose on one method (closes H6c).
     */
    public static final class ChainImpl implements XposedInterface.Chain {
        final Member target;
        final Object thisObject;
        final Object[] args;
        final XposedBridge.HookNext next;
        public boolean proceeded = false;
        Object proceedResult = null;

        public ChainImpl(Member target, Object thisObject, Object[] args,
                XposedBridge.HookNext next) {
            this.target = target;
            this.thisObject = thisObject;
            this.args = args;
            this.next = next;
        }

        @Override
        public Object getThisObject() {
            return thisObject;
        }

        @Override
        public Executable getExecutable() {
            return (Executable) target;
        }

        /** Host convenience (not part of upstream Chain): raw backup key. */
        public Member getMember() {
            return target;
        }

        @Override
        public java.util.List<Object> getArgs() {
            return java.util.Collections.unmodifiableList(
                    java.util.Arrays.asList(args));
        }

        @Override
        public Object getArg(int index) {
            return args[index];
        }

        @Override
        public Object proceed() throws Throwable {
            return proceed(args);
        }

        @Override
        public Object proceed(Object[] callArgs) throws Throwable {
            proceeded = true;
            proceedResult = next.proceed(callArgs);
            return proceedResult;
        }

        @Override
        public Object proceedWith(Object thisObject) throws Throwable {
            return proceedWith(thisObject, args);
        }

        @Override
        public Object proceedWith(Object thisObject, Object[] callArgs) throws Throwable {
            proceeded = true;
            proceedResult = next.proceedWith(thisObject, callArgs);
            return proceedResult;
        }
    }
}
