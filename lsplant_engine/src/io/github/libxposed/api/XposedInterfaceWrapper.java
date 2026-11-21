package io.github.libxposed.api;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.pixel.customparts.manager.lsplant.LsplantBridge;

/**
 * Modern host-capability surface (API 100/101/102). Default engine-backed
 * implementation; modules (and the host itself, as the API-100
 * {@code base}) call these directly.
 */
public class XposedInterfaceWrapper implements XposedInterface {

    private XposedInterface attachedBase;
    private Runnable attachedDetachImpl;

    /**
     * Attaches the framework interface to the module (upstream API-102
     * contract). Our engine is natively backed, so the base is kept only
     * for compatibility; dispatch never routes through it.
     *
     * @throws IllegalStateException if already attached.
     */
    public final void attachFramework(XposedInterface base, Runnable detachImpl) {
        if (attachedBase != null) {
            throw new IllegalStateException("Framework already attached");
        }
        attachedBase = base;
        attachedDetachImpl = detachImpl;
    }

    /**
     * Stops subsequent lifecycle callbacks for the calling module entry.
     * Idempotent. The host ({@code XposedModuleHost}) drops detached
     * instances from all future dispatches; hooks already installed stay
     * installed (unhook them explicitly if needed).
     */
    public final void detach() {
        try {
            org.pixel.customparts.manager.lsplant.XposedModuleHost
                    .noteDetached(this);
        } catch (Throwable ignored) {
        }
        Runnable impl = attachedDetachImpl;
        if (impl != null) {
            try {
                impl.run();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public XposedInterface.HookBuilder hook(final Executable executable) {
        return hook(executable, PRIORITY_DEFAULT);
    }

    @Override
    public XposedInterface.HookBuilder hook(final Executable executable, final int priority) {
        final java.lang.reflect.Member target = (java.lang.reflect.Member) executable;
        return new XposedInterface.HookBuilder() {
            // NOTE: this anonymous class implements XposedInterface.HookBuilder,
            // so the NESTED XposedInterface.ExceptionMode shadows the package
            // top-level one here — the top-level type is always spelled out.
            private volatile io.github.libxposed.api.ExceptionMode mode =
                    io.github.libxposed.api.ExceptionMode.DEFAULT;
            private volatile int prio = priority;
            private volatile String id = null;

            @Override
            public XposedInterface.HookHandle intercept(final XposedInterface.Hooker hooker) {
                final de.robv.android.xposed.XposedBridge.ModernHook cb =
                        new de.robv.android.xposed.XposedBridge.ModernHook(prio) {
                            @Override
                            public Object interceptModern(XposedInterface.Chain chain)
                                    throws Throwable {
                                return hooker.intercept(chain);
                            }

                            @Override
                            public io.github.libxposed.api.ExceptionMode getExceptionMode() {
                                return mode;
                            }
                        };
                if (id != null) {
                    cb.setHookId(id);
                }
                de.robv.android.xposed.XposedBridge.hookMethod(target, cb);
                return new ModernHandle(target, cb);
            }

            @Override
            public XposedInterface.HookBuilder setExceptionMode(
                    io.github.libxposed.api.ExceptionMode m) {
                if (m != null) mode = m;
                return this;
            }

            @Override
            public XposedInterface.HookBuilder setExceptionMode(
                    XposedInterface.ExceptionMode m) {
                // API-102 nested layout: same constant names, convert one-to-one.
                if (m != null) mode = io.github.libxposed.api.ExceptionMode.valueOf(m.name());
                return this;
            }

            @Override
            public XposedInterface.HookBuilder setPriority(int p) {
                prio = p;
                return this;
            }

            @Override
            public XposedInterface.HookBuilder setId(String hookId) {
                id = hookId;
                return this;
            }
        };
    }

    @Override
    public boolean deoptimize(Executable executable) {
        try {
            LsplantBridge.deoptimize((java.lang.reflect.Member) executable);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("XposedInterfaceWrapper", "deoptimize failed", t);
            return false;
        }
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public Invoker<?, Method> getInvoker(Method method) {
        final java.lang.reflect.Member target = method;
        return new Invoker() {
            private volatile Type type =
                    new Type.Chain(Type.Chain.FULL.maxPriority());

            @Override
            public Invoker<?, Method> setType(Type t) {
                if (t != null) type = t;
                return this;
            }

            @Override
            public Object invoke(Object thisObject, Object... args)
                    throws InvocationTargetException, IllegalArgumentException,
                    IllegalAccessException {
                try {
                    if (type instanceof Type.Origin) {
                        return LsplantBridge.invokeBackup(target, thisObject, args);
                    }
                    int maxPriority = ((Type.Chain) type).maxPriority();
                    return de.robv.android.xposed.XposedBridge.invokeWithMaxPriority(
                            target, thisObject, args, maxPriority);
                } catch (InvocationTargetException | IllegalArgumentException
                        | IllegalAccessException e) {
                    throw e;
                } catch (Throwable t) {
                    throw new InvocationTargetException(t);
                }
            }

            @Override
            public Object invokeSpecial(Object thisObject, Object... args)
                    throws InvocationTargetException, IllegalArgumentException,
                    IllegalAccessException {
                // Approximation: the unhooked original body. True non-virtual
                // dispatch would need a caller-sensitive MethodHandle; no
                // in-scope module needs it (super-ctor path equivalent).
                try {
                    return LsplantBridge.invokeBackup(target, thisObject, args);
                } catch (InvocationTargetException | IllegalArgumentException
                        | IllegalAccessException e) {
                    throw e;
                } catch (Throwable t) {
                    throw new InvocationTargetException(t);
                }
            }
        };
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public <T> CtorInvoker<T> getInvoker(Constructor<T> constructor) {
        final java.lang.reflect.Member target = constructor;
        return new CtorInvoker<T>() {
            private volatile Type type =
                    new Type.Chain(Type.Chain.FULL.maxPriority());

            @Override
            public CtorInvoker<T> setType(Type t) {
                if (t != null) type = t;
                return this;
            }

            @Override
            public Object invoke(Object thisObject, Object... args)
                    throws InvocationTargetException, IllegalArgumentException,
                    IllegalAccessException {
                try {
                    if (type instanceof Type.Origin) {
                        return LsplantBridge.invokeBackup(target, thisObject, args);
                    }
                    int maxPriority = ((Type.Chain) type).maxPriority();
                    return de.robv.android.xposed.XposedBridge.invokeWithMaxPriority(
                            target, thisObject, args, maxPriority);
                } catch (InvocationTargetException | IllegalArgumentException
                        | IllegalAccessException e) {
                    throw e;
                } catch (Throwable t) {
                    throw new InvocationTargetException(t);
                }
            }

            @Override
            @SuppressWarnings("unchecked")
            public T newInstance(Object... args)
                    throws InvocationTargetException, IllegalArgumentException,
                    IllegalAccessException, InstantiationException {
                try {
                    return (T) LsplantBridge.invokeBackup(target, null, args);
                } catch (InvocationTargetException | IllegalArgumentException
                        | IllegalAccessException | InstantiationException e) {
                    throw e;
                } catch (Throwable t) {
                    throw new InvocationTargetException(t);
                }
            }

            @Override
            public <U> U newInstanceSpecial(Class<U> subClass, Object... args)
                    throws InvocationTargetException, IllegalArgumentException,
                    IllegalAccessException, InstantiationException {
                throw new UnsupportedOperationException(
                        "newInstanceSpecial is not supported by this host");
            }

            @Override
            public Object invokeSpecial(Object thisObject, Object... args)
                    throws InvocationTargetException, IllegalArgumentException,
                    IllegalAccessException {
                try {
                    return LsplantBridge.invokeBackup(target, thisObject, args);
                } catch (InvocationTargetException | IllegalArgumentException
                        | IllegalAccessException e) {
                    throw e;
                } catch (Throwable t) {
                    throw new InvocationTargetException(t);
                }
            }
        };
    }

    @Override
    public XposedInterface.HookBuilder hookClassInitializer(Class<?> origin) {
        // Unsupported by this host (parity with the documented upstream
        // semantics): report it as a hook failure at intercept() time, not
        // at builder time, so `setId/setPriority` chains behave.
        final Class<?> target = origin;
        return new XposedInterface.HookBuilder() {
            @Override
            public XposedInterface.HookHandle intercept(XposedInterface.Hooker hooker) {
                throw new io.github.libxposed.api.error.HookFailedError(
                        "hookClassInitializer (<clinit> hooks) is not supported by this host: "
                                + target);
            }

            @Override
            public XposedInterface.HookBuilder setExceptionMode(
                    io.github.libxposed.api.ExceptionMode mode) {
                return this;
            }

            @Override
            public XposedInterface.HookBuilder setExceptionMode(
                    XposedInterface.ExceptionMode mode) {
                return this;
            }

            @Override
            public XposedInterface.HookBuilder setPriority(int priority) {
                return this;
            }

            @Override
            public XposedInterface.HookBuilder setId(String hookId) {
                return this;
            }
        };
    }

    @Override
    public String getFrameworkName() {
        return "PixelExtraParts";
    }

    @Override
    public String getFrameworkVersion() {
        // Keep in sync with the app versionName (app/AndroidManifest.xml).
        return "2.0.0";
    }

    @Override
    public long getFrameworkVersionCode() {
        // Keep in sync with the app versionCode (app/AndroidManifest.xml).
        // NOTE: this is the framework's own version, NOT the Xposed API
        // level (see LIB_API / getApiVersion, which stays 102).
        return 200L;
    }

    @Override
    public long getFrameworkProperties() {
        return PROP_CAP_SYSTEM | PROP_CAP_REMOTE;
    }

    @Override
    public int getApiVersion() {
        return LIB_API;
    }

    @Override
    public void log(int priority, String tag, String message) {
        android.util.Log.println(priority, tag, message);
    }

    @Override
    public void log(int priority, String tag, String message, Throwable throwable) {
        android.util.Log.println(priority, tag,
                message + "\n" + android.util.Log.getStackTraceString(throwable));
    }

    @Override
    public android.content.pm.ApplicationInfo getModuleApplicationInfo() {
        throw new UnsupportedOperationException(
                "getModuleApplicationInfo needs a module context (see XposedModule)");
    }

    @Override
    public android.content.SharedPreferences getRemotePreferences(String group) {
        throw new UnsupportedOperationException(
                "getRemotePreferences needs a module context (see XposedModule)");
    }

    @Override
    public String[] listRemoteFiles() {
        throw new UnsupportedOperationException(
                "listRemoteFiles is not supported by this host");
    }

    @Override
    public android.os.ParcelFileDescriptor openRemoteFile(String name)
            throws java.io.FileNotFoundException {
        throw new UnsupportedOperationException(
                "openRemoteFile is not supported by this host");
    }

    /** Handle backing {@link #hook(Executable)} with id + atomic replace. */
    static final class ModernHandle implements XposedInterface.HookHandle {
        private final java.lang.reflect.Member target;
        private volatile de.robv.android.xposed.XposedBridge.ModernHook cb;
        private volatile boolean valid = true;

        ModernHandle(java.lang.reflect.Member target,
                de.robv.android.xposed.XposedBridge.ModernHook cb) {
            this.target = target;
            this.cb = cb;
        }

        @Override
        public Executable getExecutable() {
            return (Executable) target;
        }

        @Override
        public synchronized void unhook() {
            if (!valid) return;
            valid = false;
            try {
                de.robv.android.xposed.XposedBridge.unhookMethod(target, cb);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public String getId() {
            de.robv.android.xposed.XposedBridge.ModernHook c = cb;
            return c != null ? c.getHookId() : null;
        }

        @Override
        public synchronized XposedInterface.HookHandle replaceHook(
                final XposedInterface.Hooker hooker) {
            if (!valid) {
                throw new IllegalStateException("Hook handle is no longer valid");
            }
            final de.robv.android.xposed.XposedBridge.ModernHook old = cb;
            final io.github.libxposed.api.ExceptionMode mode = old.getExceptionMode();
            final String hookId = old.getHookId();
            final int prio;
            try {
                prio = old.priority;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
            unhook();
            final de.robv.android.xposed.XposedBridge.ModernHook replacement =
                    new de.robv.android.xposed.XposedBridge.ModernHook(prio) {
                        @Override
                        public Object interceptModern(XposedInterface.Chain chain)
                                throws Throwable {
                            return hooker.intercept(chain);
                        }

                        @Override
                        public io.github.libxposed.api.ExceptionMode getExceptionMode() {
                            return mode;
                        }
                    };
            if (hookId != null) {
                replacement.setHookId(hookId);
            }
            de.robv.android.xposed.XposedBridge.hookMethod(target, replacement);
            // The old handle is spent; hand out a fresh valid one.
            ModernHandle next = new ModernHandle(target, replacement);
            cb = replacement;
            valid = true;
            return next;
        }
    }
}
