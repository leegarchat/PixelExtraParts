package org.pixel.customparts.manager.lsplant;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XposedBridge;

/**
 * Java side of the LSPlant hook backend.
 *
 * <p>LSPlant native hook backend: one native hook per
 * {@link Member}, dispatching to the Xposed callback chain held by
 * {@link XposedBridge}. Hook files are untouched — they keep talking
 * {@code de.robv.android.xposed.*}.
 *
 * <p>The matching native glue ({@code liblspbridge.so}) provides
 * {@code nativeDoHook}/{@code nativeDeoptimize} with
 * JNI names derived from this class. The LSPlant/Dobby engine behind the
 * glue is bound at runtime: an already-injected foreign engine
 * (Vector/LSPosed) is reused, otherwise our own {@code /system} prebuilts
 * are loaded — never both in one process.
 */
public final class LsplantBridge {
    private static final String TAG = "LsplantBridge";
    private static final String LIB_NAME = "lsplant";

    private static volatile boolean libraryLoaded;
    private static volatile boolean initOk;

    /**
     * True when bound to an already-loaded foreign engine (Vector/LSPosed)
     * instead of our own prebuilts. APK-module hosts must stand down then
     * (the foreign framework routes modules itself); JAR addons keep
     * working through this bridge.
     */
    private static volatile boolean foreignEngine;

    /**
     * True when a recognizable foreign engine is present but unbindable
     * (hidden/stripped symbols): our own engine must NOT load on top
     * (double-hooked ART). APK hosts stand down via
     * {@link #isForeignEngine()}; JAR hooks are refused too.
     */
    private static volatile boolean unusableForeignEngine;

    public static boolean isForeignEngine() {
        return foreignEngine;
    }

    /** See {@link #unusableForeignEngine}. Never throws. */
    public static boolean isForeignEngineUnusable() {
        return unusableForeignEngine;
    }

    /** Member -> native backup (Method, or Constructor for <init> targets). */
    private static final Map<Member, Object> backups = new ConcurrentHashMap<>();

    private LsplantBridge() {
    }

    /**
     * Java-level foreign-engine probe (Vector/LSPosed): its entry class
     * ({@code org.matrix.vector.core.Main}) is only loadable when Vector
     * actually injected this process. Native symbol probing can NEVER bind
     * it (static LSPlant link, zero exports), so a visible Main class means
     * "foreign engine active but unusable" — never load our own core on top
     * (double-hooked ART). Never throws.
     */
    private static boolean isVectorInjected() {
        try {
            Class.forName("org.matrix.vector.core.Main", false,
                    LsplantBridge.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Loads the native backend (once per process). Prefers an already-injected
     * foreign LSPlant engine (Vector/LSPosed): in that case our own
     * {@code liblsplant.so}/{@code libdobby.so} prebuilts are NOT loaded at
     * all. Returns true when the native backend is usable. Never throws.
     */
    public static synchronized boolean init() {
        if (initOk) {
            return true;
        }
        if (unusableForeignEngine) {
            return false;
        }
        // LSPlant keeps the hidden-API blacklist disabled process-wide.
        // Without this, hooks running with a modern targetSdk (e.g. GCam on
        // API 37) get "using reflection: denied" on platform hidden methods
        // (observed: CameraMetadataNative.set for the torch hook).
        exemptHiddenApi();
        // Vector's engine is statically linked (no bindable symbols): if its
        // entry class is visible, the foreign core is already initialized in
        // this process — stand down instead of double-hooking ART.
        // JAR addons are refused here too (no Hook entry points to reuse).
        if (isVectorInjected()) {
            Log.w(TAG, "Vector/LSPosed injected in this process (static engine) — standing down");
            foreignEngine = true;
            unusableForeignEngine = true;
            libraryLoaded = true;
            initOk = false;
            return false;
        }
        if (!libraryLoaded) {
            int foreignState = 0;
            try {
                foreignState = nativeForeignState();
            } catch (UnsatisfiedLinkError e) {
                // Old prebuilt without the state probe: fall back to the
                // legacy boolean probe (one maps scan, F5).
                try {
                    foreignState = nativeForeignEnginePresent() ? 1 : 0;
                } catch (Throwable t) {
                    Log.w(TAG, "Foreign engine probe failed, using own prebuilts: " + t);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Foreign engine probe failed, using own prebuilts: " + t);
            }
            if (foreignState == 2) {
                // DETECTED_UNUSABLE: foreign traces, no bindable symbols.
                // Stand down completely: loading our prebuilts would
                // double-hook ART and crash the process.
                Log.w(TAG, "Foreign engine detected but unusable — standing down");
                foreignEngine = true;
                unusableForeignEngine = true;
                libraryLoaded = true;
                initOk = false;
                return false;
            }
            // F5: single maps scan. The state probe already ran it; the
            // legacy boolean probe fires ONLY as a fallback for old
            // prebuilts lacking nativeForeignState (UnsatisfiedLinkError).
            boolean foreign = foreignState == 1;
            if (foreign) {
                Log.i(TAG, "Reusing foreign LSPlant engine, own prebuilts skipped");
                foreignEngine = true;
                libraryLoaded = true;
            } else {
                try {
                    System.loadLibrary(LIB_NAME);
                    System.loadLibrary("dobby");
                    libraryLoaded = true;
                } catch (Throwable t) {
                    Log.e(TAG, "Failed to load own LSPlant prebuilts", t);
                    return false;
                }
            }
        }
        try {
            initOk = nativeInit();
        } catch (Throwable t) {
            Log.e(TAG, "LSPlant native init failed", t);
            initOk = false;
        }
        return initOk;
    }

    /**
     * Installs (or reuses) the LSPlant hook for {@code method} and records the
     * native backup for {@link #invokeBackup}. The per-method dispatcher is
     * created on first hook and shared by every {@code XC_MethodHook} that
     * {@link XposedBridge} chains onto the same member.
     *
     * @return true when the method is (now) hooked through LSPlant.
     */
    public static boolean hookMember(Member method,
            de.robv.android.xposed.XposedBridge.LSPlantDispatcher dispatcher) {
        if (!init()) {
            return false;
        }
        try {
            Object backup = nativeDoHook(method, dispatcher, dispatcher.getCallbackMethod());
            if (backup == null) {
                Log.e(TAG, "LSPlant hook failed for " + method);
                return false;
            }
            // H6d: backups must bypass Java access checks (private app
            // methods are the common hook target).
            try {
                ((java.lang.reflect.AccessibleObject) backup).setAccessible(true);
            } catch (Throwable ignored) {
            }
            backups.putIfAbsent(method, backup);
            dispatcher.attachBackup(backups.get(method));
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "LSPlant hook threw for " + method, t);
            return false;
        }
    }

    /**
     * Calls the original implementation of an LSPlant-hooked member, mirroring
     * {@code XposedBridge.invokeOriginalMethod} semantics.
     */
    public static Object invokeBackup(Member method, Object thisObject, Object[] args)
            throws Throwable {
        Object backup = backups.get(method);
        if (backup == null) {
            throw new IllegalStateException("No LSPlant backup for " + method);
        }
        try {
            // H6d: LSPlant 6.4 returns a Method body-backup for <init>
            // hooks — it initializes the EXISTING thisObject via
            // Method.invoke. The Constructor branch serves newInstanceOrigin
            // (thisObject == null) only; with a live instance it would
            // silently build a second object instead of initializing this.
            if (backup instanceof Constructor) {
                if (thisObject == null) {
                    return ((Constructor<?>) backup).newInstance(args);
                }
                Log.e(TAG, "Constructor backup invoked with non-null thisObject for "
                        + method + " — refusing to create a second instance");
                throw new IllegalStateException(
                        "Cannot invoke <init> backup on existing instance: " + method);
            }
            return ((Method) backup).invoke(thisObject, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        }
    }

    /** Best-effort deopt of a (usually caller) method; never throws. */
    public static void deoptimize(Member method) {
        if (method == null || !init()) {
            return;
        }
        try {
            nativeDeoptimize(method);
        } catch (Throwable t) {
            Log.w(TAG, "LSPlant deoptimize failed for " + method + ": " + t);
        }
    }

    /**
     * Process-wide hidden-API exemption ({@code "L"} = everything), as the
     * previous engine did at startup. Reflection-safe across releases.
     */
    private static void exemptHiddenApi() {
        try {
            Class<?> vmRuntime = Class.forName("dalvik.system.VMRuntime");
            Object runtime = vmRuntime.getDeclaredMethod("getRuntime").invoke(null);
            vmRuntime.getDeclaredMethod("setHiddenApiExemptions", String[].class)
                    .invoke(runtime, (Object) new String[]{"L"});
        } catch (Throwable t) {
            Log.w(TAG, "Hidden-API exemption failed: " + t);
        }
    }

    // ---- JNI (implemented in our liblspbridge.so glue; the LSPlant/Dobby
    // engine behind it is bound at runtime — foreign or own) ----

    /** Runs {@code lsplant::Init} state check; true when hooking is usable. */
    private static native boolean nativeInit();

    /**
     * True when an LSPlant engine not shipped by us is already loaded in this
     * process (Vector/LSPosed). No engine code is executed by the probe.
     */
    private static native boolean nativeForeignEnginePresent();

    /**
     * Foreign-engine state without loading anything: 0 = none, 1 = bound
     * (usable Hook/UnHook/Deoptimize), 2 = detected but unusable
     * (recognizable traces, hidden symbols — stand down, never load ours).
     */
    private static native int nativeForeignState();

    /**
     * Mirrors {@code lsplant::Hook(env, target, hooker, callback)}.
     *
     * @return backup method object (invoke it to run the original), or null.
     */
    private static native Object nativeDoHook(Object target, Object hooker, Object callback);

    /** Mirrors {@code lsplant::Deoptimize}. */
    private static native void nativeDeoptimize(Object method);
}
