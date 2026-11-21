package io.github.libxposed.api;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Modern (API 101/102) hooking surface, backed by our LSPlant engine.
 * Mirrors upstream {@code libxposed-api} 102 (sans annotations, which are
 * not on this compile classpath): same constants, same nested types, same
 * around-style {@link Chain} contract (return value IS the result,
 * thrown exception IS the call outcome, {@code proceed()} continues
 * downstream). Modules compiled against real libxposed link unchanged.
 */
public interface XposedInterface {

    /** API version 101 (first API version; modules load in scope processes). */
    int API_101 = 101;

    /** API version 102 (hot reload, replaceable hooks, id-identified hooks). */
    int API_102 = 102;

    /** The API version of this library. */
    int LIB_API = API_102;

    /** The framework can hook system_server and other system processes. */
    long PROP_CAP_SYSTEM = 1L;

    /** The framework provides remote preferences and remote files support. */
    long PROP_CAP_REMOTE = 1L << 1;

    /** The framework disallows Xposed API access via reflection or dynamic code. */
    long PROP_RT_API_PROTECTION = 1L << 2;

    /** The default hook priority. */
    int PRIORITY_DEFAULT = 50;

    /** Execute at the end of the interception chain. */
    int PRIORITY_LOWEST = Integer.MIN_VALUE;

    /** Execute at the beginning of the interception chain. */
    int PRIORITY_HIGHEST = Integer.MAX_VALUE;

    /** Single-method interceptor (replaces before/after pair). */
    interface Hooker {
        Object intercept(Chain chain) throws Throwable;
    }

    /**
     * Exception policy for a hook (API 102 layout: nested in
     * {@code XposedInterface}, binary name
     * {@code XposedInterface$ExceptionMode}).
     *
     * <p>Mirrors the top-level {@code io.github.libxposed.api.ExceptionMode}
     * one-to-one (same constants, same semantics) — modules compiled against
     * either layout link and run here. The host converts nested values to
     * the top-level ones in {@code HookBuilder} overloads.
     */
    enum ExceptionMode {
        DEFAULT,
        PROTECTIVE,
        PASSTHROUGH
    }

    /** Invocation context handed to {@link Hooker}. */
    interface Chain {
        Executable getExecutable();

        Object getThisObject();

        List<Object> getArgs();

        Object getArg(int index);

        Object proceed() throws Throwable;

        Object proceed(Object[] args) throws Throwable;

        Object proceedWith(Object thisObject) throws Throwable;

        Object proceedWith(Object thisObject, Object[] args) throws Throwable;
    }

    /** Binds a {@link Hooker} to a hooked executable. */
    interface HookBuilder {
        HookHandle intercept(Hooker hooker);

        HookBuilder setExceptionMode(io.github.libxposed.api.ExceptionMode mode);

        /**
         * Overload for modules compiled against the API-102 layout with the
         * nested {@code XposedInterface.ExceptionMode}: converted one-to-one
         * to the top-level mode (same constant names).
         */
        HookBuilder setExceptionMode(ExceptionMode mode);

        HookBuilder setPriority(int priority);

        HookBuilder setId(String id);
    }

    /** Opaque handle for a single interception. */
    interface HookHandle {
        Executable getExecutable();

        void unhook();

        String getId();

        HookHandle replaceHook(Hooker hooker);
    }

    /**
     * Invoker for a method or constructor. Invocations through invokers
     * bypass access checks. Mirrors upstream (sealed type + records).
     */
    interface Invoker<T extends Invoker<T, U>, U extends Executable> {
        /** Type of the invoker, which determines the hook chain to be invoked. */
        sealed interface Type permits Type.Origin, Type.Chain {
            /** Invokes the original executable, skipping all hooks. */
            record Origin() implements Type {
            }

            /** A convenience constant for {@link Origin}. */
            Origin ORIGIN = new Origin();

            /**
             * Invokes the executable through the hook chain, skipping hooks
             * with priority higher than the given value.
             */
            record Chain(int maxPriority) implements Type {
                /** Invoking the executable with full hook chain. */
                public static final Chain FULL = new Chain(PRIORITY_HIGHEST);

                /**
                 * Legacy accessor kept for modules compiled against the
                 * pre-102 class-shaped hierarchy.
                 */
                public int getMaxPriority() {
                    return maxPriority;
                }
            }
        }

        /**
         * Sets the type of the invoker (default: full chain).
         */
        T setType(Type type);

        /**
         * Invokes the method (or constructor) through the selected chain.
         */
        Object invoke(Object thisObject, Object... args)
                throws InvocationTargetException, IllegalArgumentException,
                IllegalAccessException;

        /**
         * Invokes the non-virtual method (or constructor) on the given
         * instance, like {@code super.xxx()} in a hooked constructor.
         */
        Object invokeSpecial(Object thisObject, Object... args)
                throws InvocationTargetException, IllegalArgumentException,
                IllegalAccessException;
    }

    /**
     * Invoker for a constructor.
     */
    interface CtorInvoker<T> extends Invoker<CtorInvoker<T>, Constructor<T>> {
        @Override
        CtorInvoker<T> setType(Type type);

        @Override
        Object invoke(Object thisObject, Object... args)
                throws InvocationTargetException, IllegalArgumentException,
                IllegalAccessException;

        @Override
        Object invokeSpecial(Object thisObject, Object... args)
                throws InvocationTargetException, IllegalArgumentException,
                IllegalAccessException;

        /**
         * Creates a new instance through the selected hook chain.
         */
        T newInstance(Object... args) throws InvocationTargetException,
                IllegalArgumentException, IllegalAccessException,
                InstantiationException;

        /**
         * Creates a new instance of the given subclass, initialized by the
         * parent constructor.
         */
        <U> U newInstanceSpecial(Class<U> subClass, Object... args)
                throws InvocationTargetException, IllegalArgumentException,
                IllegalAccessException, InstantiationException;
    }

    XposedInterface.HookBuilder hook(Executable executable);

    XposedInterface.HookBuilder hook(Executable executable, int priority);

    /**
     * Hook the static initializer ({@code <clinit>}) of a class.
     * The host does not support this: always throws
     * {@link UnsupportedOperationException}.
     */
    XposedInterface.HookBuilder hookClassInitializer(Class<?> origin);

    boolean deoptimize(Executable executable);

    Invoker getInvoker(java.lang.reflect.Method method);

    <T> CtorInvoker getInvoker(Constructor<T> constructor);

    String getFrameworkName();

    String getFrameworkVersion();

    long getFrameworkVersionCode();

    long getFrameworkProperties();

    int getApiVersion();

    void log(int priority, String tag, String message);

    void log(int priority, String tag, String message, Throwable throwable);

    ApplicationInfo getModuleApplicationInfo();

    SharedPreferences getRemotePreferences(String group);

    String[] listRemoteFiles();

    ParcelFileDescriptor openRemoteFile(String name) throws FileNotFoundException;
}
