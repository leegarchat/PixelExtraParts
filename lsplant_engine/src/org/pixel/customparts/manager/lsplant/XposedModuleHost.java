package org.pixel.customparts.manager.lsplant;

import android.content.Context;
import android.util.Log;

import dalvik.system.DexClassLoader;
import io.github.libxposed.api.XposedModuleInterface;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import android.provider.Settings;

import org.pixel.customparts.core.ApkModulesGate;

/**
 * Host for modern (API 101) Xposed modules (APK format).
 * Discovery: META-INF/xposed/{java_init.list,module.prop,scope.list}.
 * Instances live per process; loaded lazily on first dispatch.
 */
public class XposedModuleHost {
    private static final String TAG = "XposedModuleHost";
    private static final int HOST_API = 102;

    static class ModuleRecord {
        String id;
        String apkPath;
        /** Own package, resolved lazily (null = unresolved/fallback to id). */
        String pkgName;
        final List<String> classNames = new ArrayList<>();
        final Set<String> scopes = new HashSet<>();
        final List<XposedModuleInterface> instances = new ArrayList<>();
        boolean loaded = false;
        boolean moduleLoadedCalled = false;
    }

    private static final Map<String, ModuleRecord> modules = new HashMap<>();
    private static boolean scanned = false;

    /** System package name as seen by ActivityThread in system_server. */
    public static final String SYSTEM_PACKAGE = "android";

    /** Settings flag mirrored for the framework ss-inject gate. */
    static final String SYSTEM_MODULES_KEY = "pixelparts_xposed_has_system";

    /** Param impls (interfaces are implemented by the host, read by modules). */
    static final class LoadedParamImpl implements XposedModuleInterface.ModuleLoadedParam {
        private final ClassLoader cl;
        private final String processName;
        private final boolean systemServer;

        LoadedParamImpl(ClassLoader cl, String processName, boolean systemServer) {
            this.cl = cl;
            this.processName = processName;
            this.systemServer = systemServer;
        }

        @Override
        public ClassLoader getClassLoader() {
            return cl;
        }

        @Override
        public String getProcessName() {
            return processName;
        }

        @Override
        public boolean isSystemServer() {
            return systemServer;
        }
    }

    static class PkgLoadedParamImpl implements XposedModuleInterface.PackageLoadedParam {
        protected final String pkg;
        protected final ClassLoader cl;
        protected final boolean first;
        protected final android.content.pm.ApplicationInfo appInfo;

        PkgLoadedParamImpl(String pkg, ClassLoader cl, boolean first,
                android.content.pm.ApplicationInfo appInfo) {
            this.pkg = pkg;
            this.cl = cl;
            this.first = first;
            this.appInfo = appInfo;
        }

        @Override
        public String getPackageName() {
            return pkg;
        }

        @Override
        public android.content.pm.ApplicationInfo getApplicationInfo() {
            return appInfo;
        }

        @Override
        public boolean isFirstPackage() {
            return first;
        }

        @Override
        public ClassLoader getDefaultClassLoader() {
            return cl;
        }

        @Override
        public ClassLoader getClassLoader() {
            return cl;
        }
    }

    static final class PkgReadyParamImpl extends PkgLoadedParamImpl
            implements XposedModuleInterface.PackageReadyParam {
        PkgReadyParamImpl(String pkg, ClassLoader cl, boolean first,
                android.content.pm.ApplicationInfo appInfo) {
            super(pkg, cl, first, appInfo);
        }

        @Override
        public android.app.AppComponentFactory getAppComponentFactory() {
            // Staged: the host does not track the app's real factory yet;
            // a default instance satisfies the NonNull contract.
            try {
                return new android.app.AppComponentFactory();
            } catch (Throwable t) {
                return null;
            }
        }
    }

    static final class SystemStartingParamImpl
            implements XposedModuleInterface.SystemServerStartingParam {
        private final ClassLoader cl;

        SystemStartingParamImpl(ClassLoader cl) {
            this.cl = cl;
        }

        @Override
        public ClassLoader getClassLoader() {
            return cl;
        }
    }

    /**
     * Module instances that called {@code XposedInterfaceWrapper.detach()}.
     * The host drops them from all future lifecycle dispatches
     * (onModuleLoaded/onPackageLoaded/onPackageReady/onSystemServerStarting);
     * installed hooks are unaffected (unhook explicitly).
     */
    private static final java.util.Set<Object> detachedInstances =
            java.util.Collections.newSetFromMap(
                    new java.util.WeakHashMap<Object, Boolean>());

    /**
     * API-100 path creates a separate host-side wrapper per entry; map it
     * back to the module instance so {@code detach()} on the wrapper drops
     * the right instance.
     */
    private static final java.util.Map<Object, Object> wrapperToInstance =
            new java.util.WeakHashMap<Object, Object>();

    /**
     * Marks a module wrapper/instance as detached (called from
     * {@link io.github.libxposed.api.XposedInterfaceWrapper#detach}).
     * Idempotent.
     */
    public static void noteDetached(Object key) {
        if (key == null) return;
        Object inst = key;
        synchronized (wrapperToInstance) {
            if (wrapperToInstance.containsKey(key)) {
                inst = wrapperToInstance.get(key);
            }
        }
        if (inst != null) {
            synchronized (detachedInstances) {
                detachedInstances.add(inst);
            }
        }
    }

    private static boolean isDetached(Object inst) {
        if (inst == null) return false;
        synchronized (detachedInstances) {
            return detachedInstances.contains(inst);
        }
    }

    private static void trackWrapper(Object wrapper, Object instance) {
        if (wrapper == null || instance == null || wrapper == instance) return;
        synchronized (wrapperToInstance) {
            wrapperToInstance.put(wrapper, instance);
        }
    }

    /** Settings list of manager-registered module APK paths (comma-separated). */
    static final String MODULE_LIST_KEY = "pixelparts_xposed_modules";

    /**
     * Manager-published module snapshot (H9): precomputed registry, so
     * untrusted target processes never call
     * {@code pm.getPackageArchiveInfo} / {@code getApplicationInfo(own,
     * GET_META_DATA)} (Package Visibility would return empty sets and the
     * module would silently never dispatch). Written by the manager
     * (system_app, QUERY_ALL_PACKAGES) at boot / install / scope change:
     * {@code [{"pkg","apk","type":"modern"|"legacy","scopes":[...]}, ...]}.
     * Entries carry the manager-resolved default scopes
     * (scope.list + manifest xposedscope); per-user scope_mode/custom
     * overrides in Settings.Global still layer on top.
     */
    static final String REGISTRY_KEY = "pixelparts_xposed_registry";

    /** Last exact APK-target set synced by the manager (CSV, for diff cleanup). */
    static final String SYNCED_APK_TARGETS_KEY = "pixelparts_xposed_synced_apk_targets";

    /** One parsed registry row. */
    static final class RegistryEntry {
        String pkg = "";
        String apk = "";
        String type = "modern";
        final Set<String> scopes = new HashSet<>();
    }

    /** Parses the manager snapshot; empty list when absent/broken. */
    static List<RegistryEntry> readManagerRegistry(Context context) {
        List<RegistryEntry> out = new ArrayList<>();
        String raw = null;
        try {
            raw = Settings.Global.getString(context.getContentResolver(), REGISTRY_KEY);
        } catch (Throwable ignored) {
        }
        if (raw == null || raw.isEmpty()) return out;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                RegistryEntry e = new RegistryEntry();
                e.pkg = o.optString("pkg", "");
                e.apk = o.optString("apk", "");
                e.type = o.optString("type", "modern");
                org.json.JSONArray sc = o.optJSONArray("scopes");
                if (sc != null) {
                    for (int j = 0; j < sc.length(); j++) {
                        String s = sc.optString(j, "").trim();
                        if (!s.isEmpty()) e.scopes.add(s);
                    }
                }
                if (!e.pkg.isEmpty() && !e.apk.isEmpty()) out.add(e);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Bad module registry snapshot, ignoring", t);
        }
        return out;
    }

    /** Reads non-blank, non-comment lines from a zip entry (UTF-8). */
    static List<String> readZipLines(String apkPath, String entryName) {
        List<String> out = new ArrayList<>();
        ZipFile zip = null;
        BufferedReader br = null;
        try {
            zip = new ZipFile(apkPath);
            ZipEntry e = zip.getEntry(entryName);
            if (e == null) return out;
            br = new BufferedReader(
                    new InputStreamReader(zip.getInputStream(e), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) out.add(line);
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (Throwable ignored) {
                }
            }
            if (zip != null) {
                try {
                    zip.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }

    /** Fills modern records from the manager snapshot (primary source). */
    private static void scanManagerRegistry(Context context) {
        for (RegistryEntry e : readManagerRegistry(context)) {
            if (!"modern".equals(e.type)) continue;
            File apk = new File(e.apk);
            if (!apk.getName().endsWith(".apk") || !apk.canRead()) continue;
            boolean dup = false;
            for (ModuleRecord m : modules.values()) {
                if (e.apk.equals(m.apkPath)) {
                    dup = true;
                    break;
                }
            }
            if (dup) continue;
            try {
                List<String> names = readZipLines(e.apk, "META-INF/xposed/java_init.list");
                if (names.isEmpty()) continue;
                // Respect the host API ceiling like the zip scan does.
                boolean tooNew = false;
                for (String pl : readZipLines(e.apk, "META-INF/xposed/module.prop")) {
                    if (pl.startsWith("minApiVersion=")) {
                        try {
                            if (Integer.parseInt(
                                    pl.substring("minApiVersion=".length())) > HOST_API) {
                                tooNew = true;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
                if (tooNew) {
                    Log.w(TAG, "Registry module " + e.pkg + " needs newer API — skipped");
                    continue;
                }
                ModuleRecord rec = new ModuleRecord();
                rec.id = moduleIdFor(apk);
                rec.apkPath = apk.getAbsolutePath();
                rec.pkgName = e.pkg;
                rec.classNames.addAll(names);
                rec.scopes.addAll(e.scopes);
                modules.put(rec.id, rec);
                Log.d(TAG, "Registry module: " + rec.id + " scopes=" + rec.scopes.size());
            } catch (Throwable t) {
                Log.w(TAG, "Registry module failed for " + e.apk, t);
            }
        }
    }

    public static synchronized void ensureScanned(Context context) {
        // TEMPORARY: APK modules disabled via ApkModulesGate (code kept).
        // Return without marking scanned so re-enabling takes effect live.
        if (!ApkModulesGate.isEnabled(context)) return;
        if (scanned) return;
        scanned = true;
        // H9: manager-published snapshot first (no PackageManager calls in
        // untrusted processes); stale zip paths fall back to local scans.
        scanManagerRegistry(context);
        scanDir(new File("/system_ext/etc/pixelparts/addons"));
        scanDir(new File("/data/pixelparts/addons"));
        scanRegisteredList(context);
        Log.d(TAG, "Module scan complete: " + modules.size() + " modern module(s).");
        // NOTE: syncSystemFlag intentionally NOT called here. Untrusted
        // processes cannot write Settings.Global (SecurityException), and
        // the system_server branch is unsupported until systemMain is
        // woven — the manager (system_app) owns this flag (writes 0).
    }

    /**
     * Modules registered by the manager UI (installed APKs whose META-INF
     * was already verified there). Modern modules carry no manifest
     * markers, so per-process zip-walking all installed apps is skipped —
     * the manager owns discovery, the engine only loads listed paths.
     */
    private static void scanRegisteredList(Context context) {
        String list = null;
        try {
            list = Settings.Global.getString(context.getContentResolver(), MODULE_LIST_KEY);
        } catch (Throwable ignored) {
        }
        if (list == null || list.isEmpty()) return;
        for (String p : list.split(",")) {
            String path = p.trim();
            if (path.isEmpty()) continue;
            File f = new File(path);
            if (!f.getName().endsWith(".apk") || !f.canRead()) continue;
            try {
                scanApk(f);
            } catch (Throwable t) {
                Log.e(TAG, "Failed to load registered module: " + path, t);
            }
        }
    }

    /**
     * Own package of an installed module APK (no install required).
     * Used for self-targeting: an enabled module always receives its own
     * package dispatch so it can report "activated".
     * NOTE: the manager UI must also set
     * {@code pixel_extra_parts_inject_package_<module-pkg>=1} on enable,
     * otherwise the module process is never injected to begin with.
     */
    static String getOwnPackage(Context context, String apkPath) {
        try {
            android.content.pm.PackageManager pm = context.getPackageManager();
            android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(apkPath,
                    android.content.pm.PackageManager.GET_META_DATA);
            if (pi != null) return pi.packageName;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void scanDir(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.getName().endsWith(".apk") || !f.canRead()) continue;
            try {
                scanApk(f);
            } catch (Throwable t) {
                Log.e(TAG, "Failed to scan module APK: " + f.getName(), t);
            }
        }
    }

    private static void scanApk(File apk) throws Exception {
        ZipFile zip = new ZipFile(apk);
        try {
            ZipEntry init = zip.getEntry("META-INF/xposed/java_init.list");
            if (init == null) return; // not a modern module (legacy path ignores APKs)
            ModuleRecord rec = new ModuleRecord();
            rec.id = moduleIdFor(apk);
            rec.apkPath = apk.getAbsolutePath();
            BufferedReader br = null;
            try {
                br = new BufferedReader(
                        new InputStreamReader(zip.getInputStream(init), "UTF-8"));
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    rec.classNames.add(line);
                }
            } finally {
                if (br != null) {
                    try {
                        br.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (rec.classNames.isEmpty()) return;
            ZipEntry prop = zip.getEntry("META-INF/xposed/module.prop");
            int minApi = 0;
            if (prop != null) {
                BufferedReader pr = null;
                try {
                    pr = new BufferedReader(
                            new InputStreamReader(zip.getInputStream(prop), "UTF-8"));
                    String pl;
                    while ((pl = pr.readLine()) != null) {
                        pl = pl.trim();
                        if (pl.startsWith("minApiVersion=")) {
                            try {
                                minApi = Integer.parseInt(pl.substring("minApiVersion=".length()));
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } finally {
                    if (pr != null) {
                        try {
                            pr.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            if (minApi > HOST_API) {
                Log.w(TAG, "Module " + rec.id + " needs API " + minApi + ", host is "
                        + HOST_API + " — skipped");
                return;
            }
            ZipEntry scope = zip.getEntry("META-INF/xposed/scope.list");
            if (scope != null) {
                BufferedReader sr = null;
                try {
                    sr = new BufferedReader(
                            new InputStreamReader(zip.getInputStream(scope), "UTF-8"));
                    String sl;
                    while ((sl = sr.readLine()) != null) {
                        sl = sl.trim();
                        if (!sl.isEmpty() && !sl.startsWith("#")) rec.scopes.add(sl);
                    }
                } finally {
                    if (sr != null) {
                        try {
                            sr.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            if (modules.containsKey(rec.id)) {
                // H9/B1: registry snapshot (scanManagerRegistry) runs before
                // the zip fallbacks — never overwrite its pkgName/scopes
                // (incl. manifest xposedscope) with a bare re-scan.
                Log.d(TAG, "Duplicate module id " + rec.id + " — keeping "
                        + modules.get(rec.id).apkPath);
                return;
            }
            for (ModuleRecord m : modules.values()) {
                if (rec.apkPath.equals(m.apkPath)) {
                    Log.d(TAG, "Duplicate module path " + rec.apkPath + " — keeping "
                            + m.id);
                    return;
                }
            }
            modules.put(rec.id, rec);
            Log.d(TAG, "Indexed modern module: " + rec.id + " classes=" + rec.classNames.size()
                    + " scopes=" + rec.scopes);
        } finally {
            try {
                zip.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Canonical settings key base: own package when known (matches the
     * manager UI, which keys everything by package), else the file id.
     */
    private static String keyBase(Context context, ModuleRecord rec) {
        if (rec.pkgName == null) {
            try {
                rec.pkgName = getOwnPackage(context, rec.apkPath);
            } catch (Throwable ignored) {
            }
        }
        return rec.pkgName != null ? rec.pkgName : rec.id;
    }

    private static boolean isModuleEnabled(Context context, ModuleRecord rec) {
        // Secure default: unknown APKs stay OFF until explicitly enabled.
        // (Manual enable: settings put global pixel_addon_<package>_enabled 1.)
        try {
            return Settings.Global.getInt(context.getContentResolver(),
                    "pixel_addon_" + keyBase(context, rec) + "_enabled", 0) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static synchronized void ensureLoaded(Context context, ModuleRecord rec,
            String packageName, String processName, ClassLoader appClassLoader) {
        if (rec.loaded) return;
        rec.loaded = true;
        // H9/B1: registry snapshot fills pkgName — PackageManager only
        // as a last resort (no visibility in untrusted processes).
        String ownPkg = rec.pkgName;
        if (ownPkg == null || ownPkg.isEmpty()) {
            try {
                ownPkg = getOwnPackage(context, rec.apkPath);
            } catch (Throwable ignored) {
            }
        }
        try {
            File odexDir = context.getDir("xposed_modules", Context.MODE_PRIVATE);
            // Module native libs (e.g. DexKit's libdexkit.so) live extracted
            // next to base.apk (<dir>/lib/<arch>/); derive the dir from the
            // APK path (no package visibility needed) so System.loadLibrary
            // from module code resolves.
            String libPath = nativeLibDirFor(rec.apkPath, odexDir);
            // PR2a: filtered parent (ModuleApiClassLoader) — the target
            // app's loader is never a parent (H5); app classes reach module
            // code only via the callback params' class loaders.
            DexClassLoader loader = new DexClassLoader(rec.apkPath,
                    odexDir.getAbsolutePath(), libPath,
                    ModuleApiClassLoader.getInstance());
            XposedModuleInterface.ModuleLoadedParam mp =
                    new LoadedParamImpl(loader, processName,
                            SYSTEM_PACKAGE.equals(packageName));
            for (String name : rec.classNames) {
                try {
                    Class<?> clazz = Class.forName(name, false, loader);
                    Object o = instantiateModule(clazz, mp, loader, processName);
                    if (o instanceof XposedModuleInterface) {
                        if (o instanceof io.github.libxposed.api.XposedModule) {
                            try {
                                ((io.github.libxposed.api.XposedModule) o)
                                        .attachHost(context, ownPkg);
                            } catch (Throwable ignored) {
                            }
                        }
                        // Upstream contract: the framework attaches each entry
                        // wrapper. Ours is engine-backed; the attach call only
                        // arms detach() bookkeeping, dispatch never delegates.
                        if (o instanceof io.github.libxposed.api.XposedInterfaceWrapper) {
                            final Object inst = o;
                            try {
                                ((io.github.libxposed.api.XposedInterfaceWrapper) o)
                                        .attachFramework(
                                                (io.github.libxposed.api.XposedInterfaceWrapper) o,
                                                () -> noteDetached(inst));
                            } catch (Throwable ignored) {
                            }
                        }
                        rec.instances.add((XposedModuleInterface) o);
                    } else {
                        Log.w(TAG, "Module class " + name + " is not an XposedModuleInterface");
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "Failed to instantiate " + name + " from " + rec.id, t);
                }
            }
            for (XposedModuleInterface inst : rec.instances) {
                if (isDetached(inst)) continue;
                try {
                    inst.onModuleLoaded(mp);
                } catch (Throwable t) {
                    Log.e(TAG, "onModuleLoaded failed for " + rec.id, t);
                }
            }
            rec.moduleLoadedCalled = true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed to load module " + rec.id, t);
        }
    }

    /**
     * Instantiates a module entry class. API 101 (no-arg) first; on
     * {@code NoSuchMethodException} falls back to the API-100
     * {@code (XposedInterface, ModuleLoadedParam)} constructor with a
     * host-side base impl. The ctor never fires callbacks — the host
     * still calls {@code onModuleLoaded} explicitly afterwards.
     */
    private static Object instantiateModule(Class<?> clazz,
            XposedModuleInterface.ModuleLoadedParam mp, ClassLoader loader,
            String processName) throws Throwable {
        try {
            return clazz.getDeclaredConstructor().newInstance();
        } catch (NoSuchMethodException e) {
            io.github.libxposed.api.XposedInterface base =
                    new io.github.libxposed.api.XposedInterfaceWrapper();
            Object created = clazz.getDeclaredConstructor(
                    io.github.libxposed.api.XposedInterface.class,
                    XposedModuleInterface.ModuleLoadedParam.class)
                    .newInstance(base, mp);
            // Separate host-side wrapper: map it to the module instance so
            // detach() on either drops the same entry, and arm the
            // upstream attach contract (engine-backed, detach bookkeeping).
            trackWrapper(base, created);
            try {
                ((io.github.libxposed.api.XposedInterfaceWrapper) base)
                        .attachFramework(
                                (io.github.libxposed.api.XposedInterface) base,
                                () -> noteDetached(created));
            } catch (Throwable ignored) {
            }
            return created;
        }
    }

    /**
     * Native library dir for an installed module APK, derived from the APK
     * path itself ({@code <dir>/base.apk} → {@code <dir>/lib/<arch>/}).
     * Returns null when nothing usable exists (pure-Java modules).
     */
    static String nativeLibDirFor(String apkPath) {
        return nativeLibDirFor(apkPath, null);
    }

    /**
     * Native library search path for a module APK, 3-step cascade (H8):
     * 1. installed {@code lib/<arch>/} dir (populated installer style);
     * 2. direct-from-APK {@code apkPath!/lib/<abi>} when the bundled
     *    {@code .so} are STORED (uncompressed — the extractNativeLibs=false
     *    standard, incl. DexKit): ART maps them straight out of the APK,
     *    no writable-dir copy, no SELinux W^X on {@code app_data_file};
     * 3. {@link #extractNativeLibs} fallback for DEFLATED {@code .so}.
     * Returns null when the module ships no native libs at all.
     */
    static String nativeLibDirFor(String apkPath, File odexDir) {
        String installed = installedLibDirFor(apkPath);
        if (installed != null) return installed;
        String direct = uncompressedApkLibDirFor(apkPath);
        if (direct != null) return direct;
        return extractNativeLibs(apkPath, odexDir);
    }

    /**
     * Step 2 of the cascade: returns {@code apkPath!/lib/<abi>} when the
     * APK bundles STORED (uncompressed, page-aligned) native libs for a
     * supported ABI. {@code DexClassLoader} hands this path to ART, which
     * mmaps the {@code .so} directly from the APK — fully bypassing the
     * W^X ban on executing files from writable app-data dirs.
     */
    static String uncompressedApkLibDirFor(String apkPath) {
        if (apkPath == null) return null;
        java.util.zip.ZipFile zip = null;
        try {
            zip = new java.util.zip.ZipFile(apkPath);
            String[] abis = candidateAbis();
            for (String abi : abis) {
                String prefix = "lib/" + abi + "/";
                java.util.Enumeration<? extends java.util.zip.ZipEntry> entries =
                        zip.entries();
                while (entries.hasMoreElements()) {
                    java.util.zip.ZipEntry e = entries.nextElement();
                    String n = e.getName();
                    if (!n.startsWith(prefix) || !n.endsWith(".so")) continue;
                    if (e.getMethod() == java.util.zip.ZipEntry.STORED) {
                        return apkPath + "!/lib/" + abi;
                    }
                    break; // this ABI present but compressed → fallback
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static String installedLibDirFor(String apkPath) {
        if (apkPath == null) return null;
        try {
            File apk = new File(apkPath);
            File parent = apk.getParentFile();
            if (parent == null) return null;
            for (String abi : candidateAbis()) {
                String arch = abi;
                int dash = abi.indexOf('-');
                // Installed layout uses the short arch (lib/arm64, lib/arm, …).
                if (dash > 0 && (abi.startsWith("arm") || abi.startsWith("x86"))) {
                    if (abi.startsWith("armeabi")) arch = "arm";
                    else if (abi.startsWith("arm64")) arch = "arm64";
                    else arch = abi.substring(0, dash);
                }
                File dir = new File(parent, "lib" + File.separator + arch);
                if (isNonEmptyDir(dir)) return dir.getAbsolutePath();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String[] candidateAbis() {
        try {
            String[] abis = android.os.Build.SUPPORTED_ABIS;
            if (abis != null && abis.length > 0) return abis;
        } catch (Throwable ignored) {
        }
        return new String[]{"arm64-v8a"};
    }

    private static boolean isNonEmptyDir(File dir) {
        try {
            if (dir != null && dir.isDirectory()) {
                String[] kids = dir.list();
                if (kids != null && kids.length > 0) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** Stable per-APK id (parent dir + file name — plain base.apk collides). */
    static String moduleIdFor(File apk) {
        String name = apk.getName().replaceAll("\\.apk$", "");
        try {
            File parent = apk.getParentFile();
            if (parent != null && !parent.getName().isEmpty()) {
                return parent.getName() + "-" + name;
            }
        } catch (Throwable ignored) {
        }
        return name;
    }

    /**
     * Extracts bundled {@code lib/<abi>/*.so} from the module APK into
     * {@code <odexDir>/lib-<id>/} (writable + executable by the host UID).
     * Skips work when the target dir already holds .so files.
     */
    private static String extractNativeLibs(String apkPath, File odexDir) {
        if (apkPath == null || odexDir == null) return null;
        File outDir = null;
        try {
            outDir = new File(odexDir, "lib-"
                    + moduleIdFor(new File(apkPath)).replaceAll("[^A-Za-z0-9_.-]", "_"));
            if (isNonEmptyDir(outDir)) return outDir.getAbsolutePath();
            outDir.mkdirs();
            if (!outDir.isDirectory()) return null;
            java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apkPath);
            try {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> entries =
                        zip.entries();
                String[] abis = candidateAbis();
                int count = 0;
                while (entries.hasMoreElements()) {
                    java.util.zip.ZipEntry e = entries.nextElement();
                    String n = e.getName();
                    if (e.isDirectory() || !n.endsWith(".so")) continue;
                    boolean wanted = false;
                    for (String abi : abis) {
                        if (n.startsWith("lib/" + abi + "/")) {
                            wanted = true;
                            break;
                        }
                    }
                    if (!wanted) continue;
                    String base = n.substring(n.lastIndexOf('/') + 1);
                    File out = new File(outDir, base);
                    if (out.exists() && out.length() == e.getSize()) {
                        count++;
                        continue;
                    }
                    java.io.InputStream in = null;
                    java.io.FileOutputStream fos = null;
                    try {
                        in = zip.getInputStream(e);
                        fos = new java.io.FileOutputStream(out);
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = in.read(buf)) > 0) fos.write(buf, 0, r);
                        fos.getFD().sync();
                    } finally {
                        if (fos != null) {
                            try {
                                fos.close();
                            } catch (Throwable ignored) {
                            }
                        }
                        if (in != null) {
                            try {
                                in.close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    out.setReadable(true, false);
                    out.setExecutable(true, false);
                    count++;
                }
                if (count > 0) {
                    Log.d(TAG, "Extracted " + count + " native lib(s) for " + apkPath);
                    return outDir.getAbsolutePath();
                }
            } finally {
                try {
                    zip.close();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Native lib extract failed for " + apkPath, t);
        }
        return null;
    }

    /** Real process name; falls back to the package when unavailable. */
    static String currentProcessName(String fallback) {
        try {
            String proc = android.app.Application.getProcessName();
            if (proc != null && !proc.isEmpty()) return proc;
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static Set<String> getEffectiveScopes(Context context, ModuleRecord rec) {
        // Mirror of AddonLoader scope_mode: 0 = manifest scope.list,
        // 1 = custom packages only, 2 = both. Default 0.
        int mode = 0;
        String base = keyBase(context, rec);
        try {
            mode = Settings.Global.getInt(context.getContentResolver(),
                    "pixel_addon_" + base + "_scope_mode", 0);
        } catch (Throwable ignored) {
        }
        Set<String> out = new HashSet<>();
        if (mode == 0 || mode == 2) {
            out.addAll(rec.scopes);
        }
        if (mode == 1 || mode == 2) {
            try {
                String custom = Settings.Global.getString(context.getContentResolver(),
                        "pixel_addon_" + base + "_packages");
                if (custom != null && !custom.isEmpty()) {
                    for (String pkg : custom.split(",")) {
                        String t = pkg.trim();
                        if (!t.isEmpty()) out.add(t);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static boolean targetsPackage(Set<String> scopes, String packageName) {
        // H8: empty scope = nowhere (never a wildcard — matches legacy).
        // Only an explicit "*" opts into every whitelisted process.
        if (scopes.isEmpty()) return false;
        if (scopes.contains("*")) return true; // explicit wildcard
        if (scopes.contains(packageName)) return true;
        return false;
    }

    /** Phase 1 (pre-Application): scan, load, onModuleLoaded + onPackageLoaded. */
    public static void dispatchPackageEarly(Context context, ClassLoader appClassLoader,
            String packageName) {
        if (!ApkModulesGate.isEnabled(context)) return; // TEMPORARY kill-switch
        if (SYSTEM_PACKAGE.equals(packageName)) return;
        ensureScanned(context);
        String processName = currentProcessName(packageName);
        android.content.pm.ApplicationInfo ai = null;
        try {
            ai = context.getPackageManager().getApplicationInfo(packageName, 0);
        } catch (Throwable ignored) {
        }
        for (ModuleRecord rec : modules.values()) {
            if (!isModuleEnabled(context, rec)) continue;
            // Self-targeting: enabled module always sees its own package
            // (Vector parity — otherwise "activated" status never shows).
            // H9: prefer the manager-resolved snapshot pkgName; the
            // PackageManager fallback needs no visibility for archiveinfo.
            boolean self = false;
            String ownPkg = rec.pkgName;
            if (ownPkg == null || ownPkg.isEmpty()) {
                try {
                    ownPkg = getOwnPackage(context, rec.apkPath);
                } catch (Throwable ignored) {
                }
            }
            if (ownPkg != null) {
                self = packageName.equals(ownPkg);
            }
            if (!self && !targetsPackage(getEffectiveScopes(context, rec), packageName)) {
                continue;
            }
            if (self) {
                // Own process: mirror the module's private prefs into the
                // shared store so targets (and status checks) see them.
                // Runs even when instantiation below fails.
                try {
                    PrefsMirror.syncIfSelf(context, packageName, ownPkg);
                } catch (Throwable ignored) {
                }
            }
            ensureLoaded(context, rec, packageName, processName, appClassLoader);
            if (rec.instances.isEmpty()) continue;
            XposedModuleInterface.PackageLoadedParam lp =
                    new PkgLoadedParamImpl(packageName, appClassLoader, true, ai);
            for (XposedModuleInterface inst : rec.instances) {
                if (isDetached(inst)) continue;
                try {
                    inst.onPackageLoaded(lp);
                } catch (Throwable t) {
                    Log.e(TAG, "onPackageLoaded failed for " + rec.id, t);
                }
            }
            // onPackageReady fires here too (same early dispatch), NOT in
            // phase 2: Vector/LSPosed parity. Modules that defeat
            // provider-attach guards (e.g. bank patchers) must have their
            // hooks installed BEFORE installContentProviders — a post-
            // provider onPackageReady would arrive after the app is dead.
            XposedModuleInterface.PackageReadyParam rp =
                    new PkgReadyParamImpl(packageName, appClassLoader, true, ai);
            for (XposedModuleInterface inst : rec.instances) {
                if (isDetached(inst)) continue;
                try {
                    inst.onPackageReady(rp);
                } catch (Throwable t) {
                    Log.e(TAG, "onPackageReady failed for " + rec.id, t);
                }
            }
        }
    }

    /**
     * Phase 2 (post-Application, pre-onCreate): module service bind.
     *
     * <p>Modern modules declare {@code XposedProvider} in their manifest.
     * On LSPosed, system_server calls its {@code call("SendBinder", ...)}
     * to hand the module an {@code IXposedService} Binder, which fires the
     * module's {@code OnServiceListener} (the "module activated" status).
     * Our host has no system_server side, so the self-process replays this
     * handshake locally in phase 2 (providers are installed by now).
     * No-op for non-self packages.
     */
    public static void dispatchPackageLate(Context context, ClassLoader appClassLoader,
            String packageName) {
        if (!ApkModulesGate.isEnabled(context)) return;
        if (SYSTEM_PACKAGE.equals(packageName)) return;
        ensureScanned(context);
        for (ModuleRecord rec : modules.values()) {
            if (!isModuleEnabled(context, rec)) continue;
            // H9/B1: registry pkgName first; PackageManager fallback only
            // when the snapshot missed this record.
            String own = rec.pkgName;
            if (own == null || own.isEmpty()) {
                try {
                    own = getOwnPackage(context, rec.apkPath);
                } catch (Throwable ignored) {
                }
            }
            if (own == null || own.isEmpty() || !packageName.equals(own)) continue;
            try {
                notifyModuleServiceBind(context, appClassLoader, own);
            } catch (Throwable t) {
                Log.w(TAG, "notifyModuleServiceBind failed for " + rec.id, t);
            }
        }
    }

    /**
     * Replays LSPosed's system_server → XposedProvider "SendBinder"
     * handshake inside the module's own process: delivers a local
     * {@code Binder} via {@code ContentResolver.call("content://<pkg>.XposedService",
     * "SendBinder", ...)}. The provider then fires the module's service
     * listener ("module activated").
     *
     * <p>R8 reality (verified against bundled provider bytecode): modern
     * modules do NOT ship {@code IXposedService} (R8 strips it, keeping only
     * the DESCRIPTOR string + {@code queryLocalInterface}), so no in-process
     * proxy can be built. Instead we send a plain {@code Binder} whose
     * {@code queryLocalInterface} returns {@code null} — exactly what a
     * cross-process LSPosed/Vector bind looks like — forcing the provider
     * onto its R8-safe {@code Stub$Proxy → transact()} path. Service calls
     * arriving later are answered in {@code onTransact} (codes verified
     * against the module's own proxy: 2 = int getter, 3 = String getter).
     */
    private static void notifyModuleServiceBind(Context context, ClassLoader appCl,
            String ownPkg) {
        java.util.List<String> scopes = new java.util.ArrayList<>();
        try {
            for (ModuleRecord rec : modules.values()) {
                String idPkg = rec.pkgName;
                if ((idPkg == null || idPkg.isEmpty()) && rec.apkPath != null) {
                    try {
                        idPkg = getOwnPackage(context, rec.apkPath);
                    } catch (Throwable ignored) {
                    }
                }
                if (ownPkg.equals(idPkg)) {
                    scopes.addAll(getEffectiveScopes(context, rec));
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        final java.util.List<String> scopeList = scopes;
        final String descriptor = "io.github.libxposed.service.IXposedService";
        android.os.Binder binder = new android.os.Binder() {
            @Override
            public android.os.IInterface queryLocalInterface(String desc) {
                // Null = "came over IPC" → provider takes the Stub$Proxy
                // transact path instead of a (here unbuildable) local proxy.
                return null;
            }

            @Override
            protected boolean onTransact(int code, android.os.Parcel data,
                    android.os.Parcel reply, int flags) throws android.os.RemoteException {
                if (code == INTERFACE_TRANSACTION) {
                    reply.writeString(descriptor);
                    return true;
                }
                try {
                    data.enforceInterface(descriptor);
                } catch (Throwable t) {
                    return super.onTransact(code, data, reply, flags);
                }
                Log.d(TAG, "IXposedService.onTransact pkg=" + ownPkg + " code=" + code);
                try {
                    switch (code) {
                        case 2: // getAPIVersion ()I — verified in module proxy
                            reply.writeNoException();
                            reply.writeInt(HOST_API);
                            return true;
                        case 3: // getFrameworkName ()String — verified in module proxy
                            reply.writeNoException();
                            reply.writeString("PixelExtraParts");
                            return true;
                        case 4: // getFrameworkVersion
                            reply.writeNoException();
                            reply.writeString("2.0.0");
                            return true;
                        case 5: // getFrameworkVersionCode
                            reply.writeNoException();
                            reply.writeLong(200L);
                            return true;
                        case 6: // getFrameworkPrivilege (0 = root)
                            reply.writeNoException();
                            reply.writeInt(0);
                            return true;
                        case 7: // getScope (module's registry scopes)
                        case 11: // getScope (verified in module proxy:
                            // no-arg transact returning createStringArrayList;
                            // the module's status check reads it on start)
                            reply.writeNoException();
                            reply.writeStringList(scopeList);
                            return true;
                        case 21: // requestRemotePreferences(group) -> Bundle{map}.
                            // Decoded from the module-bundled proxy: writes the
                            // group name, transacts 21, then readException(),
                            // readInt() flag, Bundle.CREATOR.createFromParcel(),
                            // getSerializable("map"). A missing/empty reply makes
                            // the module throw RemoteException("Framework returns
                            // null") and crash its own UI onStart — so always
                            // answer with a (possibly empty) map bundle.
                            String reqGroup = null;
                            try {
                                reqGroup = data.readString();
                            } catch (Throwable ignored) {
                            }
                            android.os.Bundle prefBundle = new android.os.Bundle();
                            try {
                                android.content.SharedPreferences rp =
                                        org.pixel.customparts.manager.lsplant.RemotePrefs
                                                .forModule(ownPkg, reqGroup);
                                java.util.Map<String, ?> all =
                                        rp != null ? rp.getAll() : null;
                                java.util.HashMap<String, Object> map =
                                        new java.util.HashMap<>();
                                if (all != null) {
                                    for (java.util.Map.Entry<String, ?> e : all.entrySet()) {
                                        Object v = e.getValue();
                                        if (v instanceof java.util.Set) {
                                            v = new java.util.HashSet<>((java.util.Set<?>) v);
                                        }
                                        map.put(e.getKey(), v);
                                    }
                                }
                                prefBundle.putSerializable("map", map);
                            } catch (Throwable t) {
                                Log.w(TAG, "requestRemotePreferences failed for "
                                        + ownPkg + "/" + reqGroup, t);
                            }
                            reply.writeNoException();
                            reply.writeInt(1);
                            prefBundle.writeToParcel(reply, 0);
                            return true;
                        default:
                            Log.w(TAG, "IXposedService.onTransact: unhandled code "
                                    + code + " for " + ownPkg);
                            return super.onTransact(code, data, reply, flags);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "IXposedService.onTransact failed for " + ownPkg, t);
                    return false;
                }
            }
        };
        try {
            android.os.Bundle extras = new android.os.Bundle();
            extras.putBinder("binder", binder);
            // NOTE: method name is "SendBinder" (capital S) — verified
            // against the module-bundled XposedProvider.call bytecode.
            android.os.Bundle res = context.getContentResolver().call(
                    android.net.Uri.parse("content://" + ownPkg + ".XposedService"),
                    "SendBinder", null, extras);
            Log.d(TAG, "sendBinder delivered for " + ownPkg + " -> " + res);
        } catch (Throwable t) {
            Log.w(TAG, "sendBinder call failed for " + ownPkg, t);
        }
    }

    /** Called from HookEntry for every injected app process. */
    public static void dispatchPackage(Context context, ClassLoader appClassLoader,
            String packageName) {
        dispatchPackageEarly(context, appClassLoader, packageName);
        dispatchPackageLate(context, appClassLoader, packageName);
    }

    /** Called once in system_server when a system-scope module is installed. */
    public static void dispatchSystem(Context context, ClassLoader ssClassLoader) {
        if (!ApkModulesGate.isEnabled(context)) return; // TEMPORARY kill-switch
        ensureScanned(context);
        for (ModuleRecord rec : modules.values()) {
            if (!isModuleEnabled(context, rec)) continue;
            if (!rec.scopes.contains("system")) continue;
            ensureLoaded(context, rec, SYSTEM_PACKAGE,
                    currentProcessName(SYSTEM_PACKAGE), ssClassLoader);
            if (rec.instances.isEmpty()) continue;
            XposedModuleInterface.SystemServerStartingParam sp =
                    new SystemStartingParamImpl(ssClassLoader);
            for (XposedModuleInterface inst : rec.instances) {
                if (isDetached(inst)) continue;
                try {
                    inst.onSystemServerStarting(sp);
                } catch (Throwable t) {
                    Log.e(TAG, "onSystemServerStarting failed for " + rec.id, t);
                }
            }
        }
    }

    /** True when at least one enabled module targets system_server. */
    public static boolean hasSystemModules(Context context) {
        ensureScanned(context);
        for (ModuleRecord rec : modules.values()) {
            if (!isModuleEnabled(context, rec)) continue;
            if (rec.scopes.contains("system")) return true;
        }
        return false;
    }

    /**
     * Manager-side only (system_app): mirrors system-module presence for
     * the framework inject gate. Until {@code systemMain} is woven the
     * system branch is unsupported, so the manager writes 0. NEVER called
     * from injected (untrusted) processes — Settings.Global writes there
     * fail with SecurityException and would gate system injection on an
     * unreliable channel (H7).
     */
    @Deprecated
    public static void syncSystemFlag(Context context) {
        boolean has = false;
        try {
            has = hasSystemModules(context);
        } catch (Throwable ignored) {
        }
        if (has) {
            Log.w(TAG, "syncSystemFlag: system-scope module present, but system_server "
                    + "injection is unsupported (systemMain not woven) — reporting 0");
        }
        try {
            Settings.Global.putInt(context.getContentResolver(), SYSTEM_MODULES_KEY, 0);
        } catch (Throwable ignored) {
        }
    }

    /** All effective scope targets of enabled modules (for whitelist sync). */
    public static synchronized Set<String> getAllModuleTargets(Context context) {
        ensureScanned(context);
        Set<String> out = new HashSet<>();
        for (ModuleRecord rec : modules.values()) {
            if (!isModuleEnabled(context, rec)) continue;
            out.addAll(getEffectiveScopes(context, rec));
        }
        out.remove(SYSTEM_PACKAGE);
        out.remove("*");
        return out;
    }
}
