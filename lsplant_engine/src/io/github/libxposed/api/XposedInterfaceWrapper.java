package io.github.libxposed.api;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;

import org.pixel.customparts.manager.lsplant.LsplantBridge;

/**
 * Modern host-capability surface (API 100/101/102). Default engine-backed
 * implementation; modules (and the host itself, as the API-100
 * {@code base}) call these directly.
 */
public class XposedInterfaceWrapper implements XposedInterface {

    @Override
    public XposedInterface.HookBuilder hook(final Executable executable) {
        return hook(executable, PRIORITY_DEFAULT);
    }

    @Override
    public XposedInterface.HookBuilder hook(final Executable executable, final int priority) {
        final java.lang.reflect.Member target = (java.lang.reflect.Member) executable;
        return new XposedInterface.HookBuilder() {
            private volatile ExceptionMode mode = ExceptionMode.DEFAULT;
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
                            public ExceptionMode getExceptionMode() {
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
            public XposedInterface.HookBuilder setExceptionMode(ExceptionMode m) {
                if (m != null) mode = m;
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
    public Invoker getInvoker(Method method) {
        final java.lang.reflect.Member target = method;
        return new Invoker() {
            private volatile Type type =
                    new Type.Chain(Type.Chain.FULL.getMaxPriority());

            @Override
            public Invoker setType(Type t) {
                if (t != null) type = t;
                return this;
            }

            @Override
            public Object invoke(Object thisObject, Object... args) throws Throwable {
                if (type instanceof Type.Origin) {
                    return LsplantBridge.invokeBackup(target, thisObject, args);
                }
                int maxPriority = ((Type.Chain) type).getMaxPriority();
                return de.robv.android.xposed.XposedBridge.invokeWithMaxPriority(
                        target, thisObject, args, maxPriority);
            }

            @Override
            public Object invokeSpecial(Object thisObject, Object... args) throws Throwable {
                // Approximation: the unhooked original body. True non-virtual
                // dispatch would need a caller-sensitive MethodHandle; no
                // in-scope module needs it (super-ctor path equivalent).
                return LsplantBridge.invokeBackup(target, thisObject, args);
            }
        };
    }

    @Override
    public <T> CtorInvoker getInvoker(Constructor<T> constructor) {
        final java.lang.reflect.Member target = constructor;
        return new CtorInvoker() {
            private volatile Invoker.Type type =
                    new Invoker.Type.Chain(Invoker.Type.Chain.FULL.getMaxPriority());

            @Override
            public CtorInvoker setType(Invoker.Type t) {
                if (t != null) type = t;
                return this;
            }

            @Override
            public Object invoke(Object thisObject, Object... args) throws Throwable {
                if (type instanceof Invoker.Type.Origin) {
                    return LsplantBridge.invokeBackup(target, thisObject, args);
                }
                int maxPriority = ((Invoker.Type.Chain) type).getMaxPriority();
                return de.robv.android.xposed.XposedBridge.invokeWithMaxPriority(
                        target, thisObject, args, maxPriority);
            }

            @Override
            public Object newInstance(Object... args) throws Throwable {
                return LsplantBridge.invokeBackup(target, null, args);
            }

            @Override
            public <U> U newInstanceSpecial(Class<U> subClass, Object... args)
                    throws Throwable {
                throw new UnsupportedOperationException(
                        "newInstanceSpecial is not supported by this host");
            }
        };
    }

    @Override
    public XposedInterface.HookBuilder hookClassInitializer(Class<?> origin) {
        throw new UnsupportedOperationException(
                "hookClassInitializer (<clinit> hooks) is not supported by this host");
    }

    @Override
    public String getFrameworkName() {
        return "PixelParts";
    }

    @Override
    public String getFrameworkVersion() {
        return "1.0";
    }

    @Override
    public long getFrameworkVersionCode() {
        return 102L;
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
            final ExceptionMode mode = old.getExceptionMode();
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
                        public ExceptionMode getExceptionMode() {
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
