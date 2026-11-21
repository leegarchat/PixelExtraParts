package android.content.res;

import android.graphics.Color;
import android.graphics.Movie;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.SparseArray;
import android.util.TypedValue;

import java.util.HashMap;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LayoutInflated;

/**
 * Xposed-compatible Resources subclass (classic
 * {@code de.robv.android.xposed} API surface, LSPosed shape).
 *
 * <p>Link-complete: every module-facing method exists with a matching
 * descriptor, so modules compiled against LSPosed/upstream link and run.
 *
 * <p>Staged behavior: instance replacements ({@code setReplacement} +
 * the {@code get*} overrides below) are honored for reads that go
 * through an {@code XResources} instance built by the host. What is NOT
 * wired yet is the framework-side installation (LSPosed swaps the app's
 * Resources object via a native hook; our engine never replaces app
 * Resources), so {@code hookLayout} callbacks are registered but not
 * fired on inflation, and per-app replacement visibility through the
 * app's own {@code Resources} is out of scope for now.
 */
public class XResources extends Resources {
    private static final HashMap<Integer, HashMap<String, Object>> sReplacements =
            new HashMap<>();
    private static final SparseArray<ColorStateList> sColorStateListCache =
            new SparseArray<>(0);

    private static final HashMap<Integer,
            HashMap<String, XposedBridge.CopyOnWriteSortedSet<XC_LayoutInflated>>>
            sLayoutCallbacks = new HashMap<>();

    private String mResDir;
    private String mPackageName;

    public XResources(AssetManager assets, DisplayMetrics metrics, Configuration config) {
        this(assets, metrics, config, "android", null);
    }

    /**
     * @param packageName value returned by {@link #getPackageName}.
     * @param resDir res dir key used to scope replacements/layout hooks
     *               (may be {@code null} for framework-wide entries).
     */
    public XResources(AssetManager assets, DisplayMetrics metrics, Configuration config,
            String packageName, String resDir) {
        super(assets, metrics, config);
        mPackageName = packageName != null ? packageName : "android";
        mResDir = resDir;
    }

    /**
     * Creates a new {@link XResources} object wrapping the given asset manager.
     * Mirrors the classic API.
     */
    public static XResources createInstance(String path, Resources origRes) {
        try {
            AssetManager assets = AssetManager.class.getDeclaredConstructor().newInstance();
            java.lang.reflect.Method addAssetPath = AssetManager.class
                    .getDeclaredMethod("addAssetPath", String.class);
            addAssetPath.setAccessible(true);
            int cookie = (Integer) addAssetPath.invoke(assets, path);
            if (cookie == 0) {
                throw new RuntimeException("addAssetPath failed for " + path);
            }
            DisplayMetrics metrics = origRes != null ? origRes.getDisplayMetrics()
                    : new DisplayMetrics();
            Configuration config = origRes != null ? origRes.getConfiguration()
                    : new Configuration();
            return new XResources(assets, metrics, config, null, path);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /**
     * Returns the name of the package that these resources belong to, or "android" for system resources.
     */
    public String getPackageName() {
        return mPackageName;
    }

    // =======================================================
    //   DEFINING REPLACEMENTS
    // =======================================================

    /**
     * Sets a replacement for an individual resource.
     */
    public void setReplacement(int id, Object replacement) {
        setReplacement(id, replacement, this);
    }

    /**
     * Sets a replacement for an individual resource.
     *
     * @deprecated Use {@link #setReplacement(String, String, String, Object)} instead.
     */
    @Deprecated
    public void setReplacement(String fullName, Object replacement) {
        int id = getIdentifier(fullName, null, null);
        if (id == 0)
            throw new NotFoundException(fullName);
        setReplacement(id, replacement, this);
    }

    /**
     * Sets a replacement for an individual resource. See the upstream docs
     * for the per-type accepted replacement objects ({@link Integer},
     * {@link String}, {@link DrawableLoader}, {@link XResForwarder}, ...).
     * Setting the replacement to {@code null} removes it.
     */
    public void setReplacement(String pkg, String type, String name, Object replacement) {
        int id = getIdentifier(name, type, pkg);
        if (id == 0)
            throw new NotFoundException(pkg + ":" + type + "/" + name);
        setReplacement(id, replacement, this);
    }

    /**
     * Sets a replacement for an individual Android framework resource.
     */
    public static void setSystemWideReplacement(int id, Object replacement) {
        setReplacement(id, replacement, null);
    }

    /**
     * Sets a replacement for an individual Android framework resource.
     *
     * @deprecated Use {@link #setSystemWideReplacement(String, String, String, Object)} instead.
     */
    @Deprecated
    public static void setSystemWideReplacement(String fullName, Object replacement) {
        int id = getSystem().getIdentifier(fullName, null, null);
        if (id == 0)
            throw new NotFoundException(fullName);
        setReplacement(id, replacement, null);
    }

    /**
     * Sets a replacement for an individual Android framework resource
     * (in the {@code android} package).
     */
    public static void setSystemWideReplacement(String pkg, String type, String name,
            Object replacement) {
        int id = getSystem().getIdentifier(name, type, pkg);
        if (id == 0)
            throw new NotFoundException(pkg + ":" + type + "/" + name);
        setReplacement(id, replacement, null);
    }

    private static void setReplacement(int id, Object replacement, XResources res) {
        String resDir = (res != null) ? res.mResDir : null;
        if (id == 0)
            throw new IllegalArgumentException("id 0 is not an allowed resource identifier");
        else if (resDir == null && id >= 0x7f000000)
            throw new IllegalArgumentException(
                    "ids >= 0x7f000000 are app specific and cannot be set for the framework");

        if (replacement instanceof Drawable)
            throw new IllegalArgumentException(
                    "Drawable replacements are deprecated since Xposed 2.1. Use DrawableLoader instead.");

        synchronized (sReplacements) {
            HashMap<String, Object> inner = sReplacements.get(id);
            if (inner == null) {
                inner = new HashMap<>();
                sReplacements.put(id, inner);
            }
            inner.put(resDir, replacement);
        }
    }

    private Object getReplacement(int id) {
        if (id <= 0)
            return null;

        HashMap<String, Object> inner;
        synchronized (sReplacements) {
            inner = sReplacements.get(id);
        }

        if (inner == null)
            return null;

        synchronized (inner) {
            Object result = inner.get(mResDir);
            if (result != null || mResDir == null)
                return result;
            return inner.get(null);
        }
    }

    /** @hide */
    @Override
    public XmlResourceParser getAnimation(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getAnimation(repId);
        }
        return super.getAnimation(id);
    }

    /** @hide */
    @Override
    public boolean getBoolean(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof Boolean) {
            return (Boolean) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getBoolean(repId);
        }
        return super.getBoolean(id);
    }

    /** @hide */
    @Override
    public int getColor(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof Integer) {
            return (Integer) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getColor(repId);
        }
        return super.getColor(id);
    }

    /** @hide */
    @Override
    public ColorStateList getColorStateList(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof ColorStateList) {
            return (ColorStateList) replacement;
        } else if (replacement instanceof Integer) {
            int color = (Integer) replacement;
            synchronized (sColorStateListCache) {
                ColorStateList result = sColorStateListCache.get(color);
                if (result == null) {
                    result = ColorStateList.valueOf(color);
                    sColorStateListCache.put(color, result);
                }
                return result;
            }
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getColorStateList(repId);
        }
        return super.getColorStateList(id);
    }

    /** @hide */
    @Override
    public float getDimension(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof DimensionReplacement) {
            return ((DimensionReplacement) replacement).getDimension(getDisplayMetrics());
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getDimension(repId);
        }
        return super.getDimension(id);
    }

    /** @hide */
    @Override
    public int getDimensionPixelOffset(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof DimensionReplacement) {
            return ((DimensionReplacement) replacement).getDimensionPixelOffset(getDisplayMetrics());
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getDimensionPixelOffset(repId);
        }
        return super.getDimensionPixelOffset(id);
    }

    /** @hide */
    @Override
    public int getDimensionPixelSize(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof DimensionReplacement) {
            return ((DimensionReplacement) replacement).getDimensionPixelSize(getDisplayMetrics());
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getDimensionPixelSize(repId);
        }
        return super.getDimensionPixelSize(id);
    }

    /** @hide */
    @Override
    public Drawable getDrawable(int id) throws NotFoundException {
        try {
            if (XposedHelpers.incrementMethodDepth("getDrawable") == 1) {
                Object replacement = getReplacement(id);
                if (replacement instanceof DrawableLoader) {
                    try {
                        Drawable result = ((DrawableLoader) replacement).newDrawable(this, id);
                        if (result != null)
                            return result;
                    } catch (Throwable t) {
                        XposedBridge.log(t);
                    }
                } else if (replacement instanceof Integer) {
                    return new ColorDrawable((Integer) replacement);
                } else if (replacement instanceof XResForwarder) {
                    Resources repRes = ((XResForwarder) replacement).getResources();
                    int repId = ((XResForwarder) replacement).getId();
                    return repRes.getDrawable(repId);
                }
            }
            return super.getDrawable(id);
        } finally {
            XposedHelpers.decrementMethodDepth("getDrawable");
        }
    }

    /** @hide */
    @Override
    public Drawable getDrawable(int id, Theme theme) throws NotFoundException {
        try {
            if (XposedHelpers.incrementMethodDepth("getDrawable") == 1) {
                Object replacement = getReplacement(id);
                if (replacement instanceof DrawableLoader) {
                    try {
                        Drawable result = ((DrawableLoader) replacement).newDrawable(this, id);
                        if (result != null)
                            return result;
                    } catch (Throwable t) {
                        XposedBridge.log(t);
                    }
                } else if (replacement instanceof Integer) {
                    return new ColorDrawable((Integer) replacement);
                } else if (replacement instanceof XResForwarder) {
                    Resources repRes = ((XResForwarder) replacement).getResources();
                    int repId = ((XResForwarder) replacement).getId();
                    return repRes.getDrawable(repId, theme);
                }
            }
            return super.getDrawable(id, theme);
        } finally {
            XposedHelpers.decrementMethodDepth("getDrawable");
        }
    }

    /** @hide */
    @Override
    public Drawable getDrawableForDensity(int id, int density) throws NotFoundException {
        try {
            if (XposedHelpers.incrementMethodDepth("getDrawableForDensity") == 1) {
                Object replacement = getReplacement(id);
                if (replacement instanceof DrawableLoader) {
                    try {
                        Drawable result =
                                ((DrawableLoader) replacement).newDrawableForDensity(this, id, density);
                        if (result != null)
                            return result;
                    } catch (Throwable t) {
                        XposedBridge.log(t);
                    }
                } else if (replacement instanceof Integer) {
                    return new ColorDrawable((Integer) replacement);
                } else if (replacement instanceof XResForwarder) {
                    Resources repRes = ((XResForwarder) replacement).getResources();
                    int repId = ((XResForwarder) replacement).getId();
                    return repRes.getDrawableForDensity(repId, density);
                }
            }
            return super.getDrawableForDensity(id, density);
        } finally {
            XposedHelpers.decrementMethodDepth("getDrawableForDensity");
        }
    }

    /** @hide */
    @Override
    public Drawable getDrawableForDensity(int id, int density, Theme theme)
            throws NotFoundException {
        try {
            if (XposedHelpers.incrementMethodDepth("getDrawableForDensity") == 1) {
                Object replacement = getReplacement(id);
                if (replacement instanceof DrawableLoader) {
                    try {
                        Drawable result =
                                ((DrawableLoader) replacement).newDrawableForDensity(this, id, density);
                        if (result != null)
                            return result;
                    } catch (Throwable t) {
                        XposedBridge.log(t);
                    }
                } else if (replacement instanceof Integer) {
                    return new ColorDrawable((Integer) replacement);
                } else if (replacement instanceof XResForwarder) {
                    Resources repRes = ((XResForwarder) replacement).getResources();
                    int repId = ((XResForwarder) replacement).getId();
                    return repRes.getDrawableForDensity(repId, density, theme);
                }
            }
            return super.getDrawableForDensity(id, density, theme);
        } finally {
            XposedHelpers.decrementMethodDepth("getDrawableForDensity");
        }
    }

    /** @hide */
    @Override
    public float getFloat(int id) {
        Object replacement = getReplacement(id);
        if (replacement instanceof Float) {
            return (Float) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getFloat(repId);
        }
        return super.getFloat(id);
    }

    /** @hide */
    @Override
    public Typeface getFont(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof Typeface) {
            return (Typeface) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getFont(repId);
        }
        return super.getFont(id);
    }

    /** @hide */
    @Override
    public float getFraction(int id, int base, int pbase) {
        Object replacement = getReplacement(id);
        if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getFraction(repId, base, pbase);
        }
        return super.getFraction(id, base, pbase);
    }

    /** @hide */
    @Override
    public int getInteger(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof Integer) {
            return (Integer) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getInteger(repId);
        }
        return super.getInteger(id);
    }

    /** @hide */
    @Override
    public int[] getIntArray(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof int[]) {
            return (int[]) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getIntArray(repId);
        }
        return super.getIntArray(id);
    }

    /** @hide */
    @Override
    public XmlResourceParser getLayout(int id) throws NotFoundException {
        // Staged: layout-inflation routing (native) is not installed, so
        // registered XC_LayoutInflated callbacks are kept for API
        // compatibility but not fired yet.
        return super.getLayout(id);
    }

    /** @hide */
    @Override
    public Movie getMovie(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getMovie(repId);
        }
        return super.getMovie(id);
    }

    /** @hide */
    @Override
    public CharSequence getQuantityText(int id, int quantity) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getQuantityText(repId, quantity);
        }
        return super.getQuantityText(id, quantity);
    }
    // getQuantityString variants are handled by getQuantityText.

    /** @hide */
    @Override
    public String[] getStringArray(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof String[]) {
            return (String[]) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getStringArray(repId);
        }
        return super.getStringArray(id);
    }

    /** @hide */
    @Override
    public CharSequence getText(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof CharSequence) {
            return (CharSequence) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getText(repId);
        }
        return super.getText(id);
    }
    // getString variants are handled by getText.

    /** @hide */
    @Override
    public CharSequence getText(int id, CharSequence def) {
        Object replacement = getReplacement(id);
        if (replacement instanceof CharSequence) {
            return (CharSequence) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getText(repId, def);
        }
        return super.getText(id, def);
    }

    /** @hide */
    @Override
    public CharSequence[] getTextArray(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof CharSequence[]) {
            return (CharSequence[]) replacement;
        } else if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getTextArray(repId);
        }
        return super.getTextArray(id);
    }

    /** @hide */
    @Override
    public void getValue(int id, TypedValue outValue, boolean resolveRefs)
            throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            repRes.getValue(repId, outValue, resolveRefs);
        } else {
            if (replacement != null) {
                XposedBridge.log("Replacement of resource ID #0x" + Integer.toHexString(id)
                        + " has no effect here; use XResForwarder instead.");
            }
            super.getValue(id, outValue, resolveRefs);
        }
    }

    /** @hide */
    @Override
    public void getValueForDensity(int id, int density, TypedValue outValue, boolean resolveRefs)
            throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            repRes.getValueForDensity(repId, density, outValue, resolveRefs);
        } else {
            if (replacement != null) {
                XposedBridge.log("Replacement of resource ID #0x" + Integer.toHexString(id)
                        + " has no effect here; use XResForwarder instead.");
            }
            super.getValueForDensity(id, density, outValue, resolveRefs);
        }
    }

    /** @hide */
    @Override
    public XmlResourceParser getXml(int id) throws NotFoundException {
        Object replacement = getReplacement(id);
        if (replacement instanceof XResForwarder) {
            Resources repRes = ((XResForwarder) replacement).getResources();
            int repId = ((XResForwarder) replacement).getId();
            return repRes.getXml(repId);
        }
        return super.getXml(id);
    }

    /**
     * Wrapper for information about an individual resource.
     */
    public static class ResourceNames {
        /** The resource ID. */
        public final int id;
        /** The resource package name as returned by {@link #getResourcePackageName}. */
        public final String pkg;
        /** The resource entry name as returned by {@link #getResourceEntryName}. */
        public final String name;
        /** The resource type name as returned by {@link #getResourceTypeName}. */
        public final String type;
        /** The full resource name as returned by {@link #getResourceName}. */
        public final String fullName;

        ResourceNames(int id, String pkg, String type, String name) {
            this.id = id;
            this.pkg = pkg;
            this.type = type;
            this.name = name;
            this.fullName = pkg + ":" + type + "/" + name;
        }

        /**
         * Returns whether all non-null parameters match the values of this object.
         */
        public boolean equals(String pkg, String name, String type, int id) {
            return (pkg == null || pkg.equals(this.pkg))
                    && (name == null || name.equals(this.name))
                    && (type == null || type.equals(this.type))
                    && (id == 0 || id == this.id);
        }
    }

    private ResourceNames getResourceNames(int id) {
        return new ResourceNames(
                id,
                getResourcePackageName(id),
                getResourceTypeName(id),
                getResourceEntryName(id));
    }

    /**
     * Generates a fake resource ID.
     *
     * <p>The parameter is just hashed, it doesn't have a deeper meaning. However, it's recommended
     * to use values with a low risk for conflicts, such as a full resource name. Calling this
     * method multiple times will return the same ID.
     *
     * @param resName A name used for hashing, see above.
     * @return The fake resource ID.
     */
    public static int getFakeResId(String resName) {
        return 0x7e000000 | (resName.hashCode() & 0x00ffffff);
    }

    /**
     * Generates a fake resource ID based on an existing resource.
     */
    public static int getFakeResId(Resources res, int id) {
        return getFakeResId(res.getResourceName(id));
    }

    /**
     * Makes any individual resource from another {@link android.content.res.Resources}
     * instance available in this {@link XResources} instance.
     */
    public int addResource(Resources res, int id) {
        int fakeId = getFakeResId(res, id);
        synchronized (sReplacements) {
            if (!sReplacements.containsKey(fakeId))
                setReplacement(fakeId, new XResForwarder(res, id));
        }
        return fakeId;
    }

    /**
     * Callback for drawable replacements.
     */
    @SuppressWarnings("UnusedParameters")
    public static abstract class DrawableLoader {
        /** Constructor. */
        public DrawableLoader() {
        }

        /**
         * Called when the hooked drawable resource has been requested.
         */
        public abstract Drawable newDrawable(XResources res, int id) throws Throwable;

        /**
         * Like {@link #newDrawable}, but called for {@code getDrawableForDensity}.
         * The default implementation uses the result of {@link #newDrawable}.
         */
        public Drawable newDrawableForDensity(XResources res, int id, int density)
                throws Throwable {
            return newDrawable(res, id);
        }
    }

    /**
     * Callback for dimension replacements.
     */
    public static class DimensionReplacement {
        private final float mValue;
        private final int mUnit;

        /**
         * @param value The value of the replacement, in the unit specified below.
         * @param unit One of the {@code COMPLEX_UNIT_*} constants in {@link TypedValue}.
         */
        public DimensionReplacement(float value, int unit) {
            mValue = value;
            mUnit = unit;
        }

        /** Called by {@link android.content.res.Resources#getDimension}. */
        public float getDimension(DisplayMetrics metrics) {
            return TypedValue.applyDimension(mUnit, mValue, metrics);
        }

        /** Called by {@link android.content.res.Resources#getDimensionPixelOffset}. */
        public int getDimensionPixelOffset(DisplayMetrics metrics) {
            return (int) TypedValue.applyDimension(mUnit, mValue, metrics);
        }

        /** Called by {@link android.content.res.Resources#getDimensionPixelSize}. */
        public int getDimensionPixelSize(DisplayMetrics metrics) {
            final float f = TypedValue.applyDimension(mUnit, mValue, metrics);
            final int res = (int) (f + 0.5f);
            if (res != 0) return res;
            if (mValue == 0) return 0;
            if (mValue > 0) return 1;
            return -1;
        }
    }

    // =======================================================
    //   INFLATING LAYOUTS (staged: registry only, no inflation routing yet)
    // =======================================================
    // NOTE: sLayoutCallbacks is declared with the other statics above.

    /**
     * Hook the inflation of a layout.
     */
    public XC_LayoutInflated.Unhook hookLayout(int id, XC_LayoutInflated callback) {
        return hookLayoutInternal(mResDir, id, safeResourceNames(id), callback);
    }

    /**
     * Hook the inflation of a layout.
     *
     * @deprecated Use {@link #hookLayout(String, String, String, XC_LayoutInflated)} instead.
     */
    @Deprecated
    public XC_LayoutInflated.Unhook hookLayout(String fullName, XC_LayoutInflated callback) {
        int id = getIdentifier(fullName, null, null);
        if (id == 0)
            throw new NotFoundException(fullName);
        return hookLayout(id, callback);
    }

    /**
     * Hook the inflation of a layout.
     */
    public XC_LayoutInflated.Unhook hookLayout(String pkg, String type, String name,
            XC_LayoutInflated callback) {
        int id = getIdentifier(name, type, pkg);
        if (id == 0)
            throw new NotFoundException(pkg + ":" + type + "/" + name);
        return hookLayout(id, callback);
    }

    /**
     * Hook the inflation of an Android framework layout (in the {@code android} package).
     */
    public static XC_LayoutInflated.Unhook hookSystemWideLayout(int id,
            XC_LayoutInflated callback) {
        if (id >= 0x7f000000)
            throw new IllegalArgumentException(
                    "ids >= 0x7f000000 are app specific and cannot be set for the framework");
        return hookLayoutInternal(null, id, null, callback);
    }

    /**
     * Hook the inflation of an Android framework layout (in the {@code android} package).
     *
     * @deprecated Use {@link #hookSystemWideLayout(String, String, String, XC_LayoutInflated)}
     *             instead.
     */
    @Deprecated
    public static XC_LayoutInflated.Unhook hookSystemWideLayout(String fullName,
            XC_LayoutInflated callback) {
        int id = getSystem().getIdentifier(fullName, null, null);
        if (id == 0)
            throw new NotFoundException(fullName);
        return hookSystemWideLayout(id, callback);
    }

    /**
     * Hook the inflation of an Android framework layout (in the {@code android} package).
     */
    public static XC_LayoutInflated.Unhook hookSystemWideLayout(String pkg, String type,
            String name, XC_LayoutInflated callback) {
        int id = getSystem().getIdentifier(name, type, pkg);
        if (id == 0)
            throw new NotFoundException(pkg + ":" + type + "/" + name);
        return hookSystemWideLayout(id, callback);
    }

    private static XC_LayoutInflated.Unhook hookLayoutInternal(String resDir, int id,
            ResourceNames resNames, XC_LayoutInflated callback) {
        if (id == 0)
            throw new IllegalArgumentException("id 0 is not an allowed resource identifier");

        HashMap<String, XposedBridge.CopyOnWriteSortedSet<XC_LayoutInflated>> inner;
        synchronized (sLayoutCallbacks) {
            inner = sLayoutCallbacks.get(id);
            if (inner == null) {
                inner = new HashMap<>();
                sLayoutCallbacks.put(id, inner);
            }
        }

        XposedBridge.CopyOnWriteSortedSet<XC_LayoutInflated> callbacks;
        synchronized (inner) {
            callbacks = inner.get(resDir);
            if (callbacks == null) {
                callbacks = new XposedBridge.CopyOnWriteSortedSet<>();
                inner.put(resDir, callbacks);
            }
        }

        callbacks.add(callback);
        XposedBridge.log("hookLayout registered (staged: inflation routing not installed yet)");

        return callback.new Unhook(resDir, id);
    }

    /** @hide */
    public static void unhookLayout(String resDir, int id, XC_LayoutInflated callback) {
        HashMap<String, XposedBridge.CopyOnWriteSortedSet<XC_LayoutInflated>> inner;
        synchronized (sLayoutCallbacks) {
            inner = sLayoutCallbacks.get(id);
            if (inner == null)
                return;
        }

        XposedBridge.CopyOnWriteSortedSet<XC_LayoutInflated> callbacks;
        synchronized (inner) {
            callbacks = inner.get(resDir);
            if (callbacks == null)
                return;
        }

        callbacks.remove(callback);
    }

    private ResourceNames safeResourceNames(int id) {
        try {
            return getResourceNames(id);
        } catch (Throwable ignored) {
            return new ResourceNames(id, mPackageName, "", "");
        }
    }
}
