package de.robv.android.xposed;

import android.util.Log;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook.MethodHookParam;

import org.pixel.customparts.manager.lsplant.LsplantBridge;
import org.pixel.customparts.manager.lsplant.LsplantXposed;

/**
 * This class contains most of Xposed's central logic, such as initialization and callbacks used by
 * the native side. It also includes methods to add new hooks.
 */
public final class XposedBridge {
	// LSPlant backend: previous engine calls removed.
	/*package*/ static final Object[] EMPTY_OBJECT_ARRAY = {};

	// LSPlant added: New API for querying supported features
	private static String[] sSupportedFeatures = new String[0];

	/**
	 * The system class loader which can be used to locate Android framework classes.
	 * Application classes cannot be retrieved from it.
	 *
	 * @see ClassLoader#getSystemClassLoader
	 */
	public static final ClassLoader BOOTCLASSLOADER = ClassLoader.getSystemClassLoader();

	/** @hide */
	public static final String TAG = LsplantXposed.TAG;

	/** @deprecated Use {@link #getXposedVersion()} instead. */
	@Deprecated
	public static int XPOSED_BRIDGE_VERSION = 93;

	// built-in handlers
	private static final Map<Member, CopyOnWriteSortedSet<XC_MethodHook>> sHookedMethodCallbacks = new HashMap<>();

	// Per-method dispatch lives in LSPlantDispatcher below (per-method
	// CopyOnWriteSortedSet routing to LsplantBridge); there is no global
	// legacy callback table in this backend.
	// /*package*/ static final CopyOnWriteSortedSet<XC_LoadPackage> sLoadedPackageCallbacks = new CopyOnWriteSortedSet<>();

	private static HookProvider hookProvider = HookProvider.LSPLANT;

	public interface HookProvider {
		/** Routes to the LSPlant backend. */
		HookProvider LSPLANT = new HookProvider() {
			@Override
			public void hook(Member method, CopyOnWriteSortedSet<XC_MethodHook> callbacks) {
				LSPlantDispatcher dispatcher = new LSPlantDispatcher(method, callbacks);
				trackDispatcher(method, dispatcher);
				if (!LsplantBridge.hookMember(method, dispatcher)) {
					XposedBridge.log("LSPlant hook failed for " + method);
				}
			}

			@Override
			public Object invokeOriginal(Member method, Object thisObject, Object[] args) throws NullPointerException, IllegalAccessException, IllegalArgumentException, InvocationTargetException {
				try {
					return LsplantBridge.invokeBackup(method, thisObject, args);
				} catch (NullPointerException | IllegalAccessException | IllegalArgumentException | InvocationTargetException e) {
					throw e;
				} catch (Throwable t) {
					throw new InvocationTargetException(t);
				}
			}
		};
		void hook(Member method, CopyOnWriteSortedSet<XC_MethodHook> callbacks);
		Object invokeOriginal(Member method, Object thisObject, Object[] args) throws
				NullPointerException, IllegalAccessException, IllegalArgumentException, InvocationTargetException;
	}

	private XposedBridge() {}

	/**
	 * Returns the currently installed version of the Xposed framework.
	 */
	public static int getXposedVersion() {
		return XPOSED_BRIDGE_VERSION;
	}

	// Added
	public static void setXposedVersion(int version) {
		XPOSED_BRIDGE_VERSION = version;
	}

	public static HookProvider getHookProvider() {
		return hookProvider;
	}

	public static void setHookProvider(HookProvider provider) {
		hookProvider = provider;
	}

	// Added: New API for querying supported features
	public static boolean isFeatureSupported(String featureName) {
		for (String f : sSupportedFeatures) {
			if (f.equalsIgnoreCase(featureName)) return true;
		}
		return false;
	}

	public static String[] getSupportedFeatures() {
		return sSupportedFeatures;
	}

	public static void setSupportedFeatures(String[] features) {
		sSupportedFeatures = features;
	}

	/**
	 * Writes a message to the Xposed error log.
	 *
	 * <p class="warning"><b>DON'T FLOOD THE LOG!!!</b> This is only meant for error logging.
	 * If you want to write information/debug messages, use logcat.
	 *
	 * @param text The log message.
	 */
	public static synchronized void log(String text) {
		Log.i(TAG, text);
	}

	/**
	 * Logs a stack trace to the Xposed error log.
	 *
	 * <p class="warning"><b>DON'T FLOOD THE LOG!!!</b> This is only meant for error logging.
	 * If you want to write information/debug messages, use logcat.
	 *
	 * @param t The Throwable object for the stack trace.
	 */
	public static synchronized void log(Throwable t) {
		Log.e(TAG, Log.getStackTraceString(t));
	}

	/**
	 * Deoptimize a method to avoid callee being inlined.
	 *
	 * @param method The method to deoptmize. Generally it should be a caller of a method that is inlined.
	 */
	public static void deoptimizeMethod(Member method) {
		LsplantBridge.deoptimize(method);
	}

	/**
	 * Hook any method (or constructor) with the specified callback. See below for some wrappers
	 * that make it easier to find a method/constructor in one step.
	 *
	 * @param hookMethod The method to be hooked.
	 * @param callback The callback to be executed when the hooked method is called.
	 * @return An object that can be used to remove the hook.
	 *
	 * @see XposedHelpers#findAndHookMethod(String, ClassLoader, String, Object...)
	 * @see XposedHelpers#findAndHookMethod(Class, String, Object...)
	 * @see #hookAllMethods
	 * @see XposedHelpers#findAndHookConstructor(String, ClassLoader, Object...)
	 * @see XposedHelpers#findAndHookConstructor(Class, Object...)
	 * @see #hookAllConstructors
	 */
	public static XC_MethodHook.Unhook hookMethod(Member hookMethod, XC_MethodHook callback) {
		if (!(hookMethod instanceof Method) && !(hookMethod instanceof Constructor<?>)) {
			throw new IllegalArgumentException("Only methods and constructors can be hooked: " + hookMethod.toString());
		}
		// LSPlant changed: We can hook interfaces' non-abstract methods
		/*else if (hookMethod.getDeclaringClass().isInterface()) {
			throw new IllegalArgumentException("Cannot hook interfaces: " + hookMethod.toString());
		}*/ else if (Modifier.isAbstract(hookMethod.getModifiers())) {
			throw new IllegalArgumentException("Cannot hook abstract methods: " + hookMethod.toString());
		}

		boolean newMethod = false;
		CopyOnWriteSortedSet<XC_MethodHook> callbacks;
		synchronized (sHookedMethodCallbacks) {
			callbacks = sHookedMethodCallbacks.get(hookMethod);
			if (callbacks == null) {
				callbacks = new CopyOnWriteSortedSet<>();
				sHookedMethodCallbacks.put(hookMethod, callbacks);
				newMethod = true;
			}
		}
		callbacks.add(callback);

		if (newMethod) {
			hookProvider.hook(hookMethod, callbacks);
		}

		return callback.new Unhook(hookMethod);
	}

	/**
	 * Removes the callback for a hooked method/constructor.
	 *
	 * @deprecated Use {@link XC_MethodHook.Unhook#unhook} instead. An instance of the {@code Unhook}
	 * class is returned when you hook the method.
	 *
	 * @param hookMethod The method for which the callback should be removed.
	 * @param callback The reference to the callback as specified in {@link #hookMethod}.
	 */
	@Deprecated
	public static void unhookMethod(Member hookMethod, XC_MethodHook callback) {
		CopyOnWriteSortedSet<XC_MethodHook> callbacks;
		synchronized (sHookedMethodCallbacks) {
			callbacks = sHookedMethodCallbacks.get(hookMethod);
			if (callbacks == null)
				return;
		}
		callbacks.remove(callback);
	}

	/**
	 * Hooks all methods with a certain name that were declared in the specified class. Inherited
	 * methods and constructors are not considered. For constructors, use
	 * {@link #hookAllConstructors} instead.
	 *
	 * @param hookClass The class to check for declared methods.
	 * @param methodName The name of the method(s) to hook.
	 * @param callback The callback to be executed when the hooked methods are called.
	 * @return A set containing one object for each found method which can be used to unhook it.
	 */
	@SuppressWarnings("UnusedReturnValue")
	public static Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> hookClass, String methodName, XC_MethodHook callback) {
		Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
		for (Member method : hookClass.getDeclaredMethods())
			if (method.getName().equals(methodName))
				unhooks.add(hookMethod(method, callback));
		return unhooks;
	}

	/**
	 * Hook all constructors of the specified class.
	 *
	 * @param hookClass The class to check for constructors.
	 * @param callback The callback to be executed when the hooked constructors are called.
	 * @return A set containing one object for each found constructor which can be used to unhook it.
	 */
	@SuppressWarnings("UnusedReturnValue")
	public static Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> hookClass, XC_MethodHook callback) {
		Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
		for (Member constructor : hookClass.getDeclaredConstructors())
			unhooks.add(hookMethod(constructor, callback));
		return unhooks;
	}

	// LSPlant backend note: legacy handleHookedMethod()/hookXxx() entry points
	// are gone; per-method dispatch is implemented by LSPlantDispatcher below,
	// backed by LsplantBridge.nativeDoHook.

	/**
	 * Basically the same as {@link Method#invoke}, but calls the original method
	 * as it was before the interception by Xposed. Also, access permissions are not checked.
	 * If the given method is not hooked, the behavior is undefined and not guaranteed
	 * will always work and may crash on other Xposed framework implementations.
	 *
	 * <p class="caution">There are very few cases where this method is needed. A common mistake is
	 * to replace a method and then invoke the original one based on dynamic conditions. This
	 * creates overhead and skips further hooks by other modules. Instead, just hook (don't replace)
	 * the method and call {@code param.setResult(null)} in {@link XC_MethodHook#beforeHookedMethod}
	 * if the original method should be skipped.
	 *
	 * @param method The method to be called.
	 * @param thisObject For non-static calls, the "this" pointer, otherwise {@code null}.
	 * @param args Arguments for the method call as Object[] array.
	 * @return The result returned from the invoked method.
	 * @throws NullPointerException
	 *             if {@code receiver == null} for a non-static method
	 * @throws IllegalAccessException
	 *             if this method is not accessible (see {@link AccessibleObject})
	 * @throws IllegalArgumentException
	 *             if the number of arguments doesn't match the number of parameters, the receiver
	 *             is incompatible with the declaring class, or an argument could not be unboxed
	 *             or converted by a widening conversion to the corresponding parameter type
	 * @throws InvocationTargetException
	 *             if an exception was thrown by the invoked method
	 */
	public static Object invokeOriginalMethod(Member method, Object thisObject, Object[] args)
			throws NullPointerException, IllegalAccessException, IllegalArgumentException, InvocationTargetException {
		return hookProvider.invokeOriginal(method, thisObject, args);
	}

	/**
	 * @hide Internal around-hook carrier for the modern
	 * {@code XposedInterface.Hooker} API. The dispatcher recognizes this
	 * type directly and routes it through the recursive chain instead of
	 * the classic before/after pair, so modern (around-style) and classic
	 * (JAR/legacy) hooks compose on the same method.
	 */
	public abstract static class ModernHook extends XC_MethodHook {
		public ModernHook() {
			super();
		}

		public ModernHook(int priority) {
			super(priority);
		}

		private volatile String hookId = null;

		public String getHookId() {
			return hookId;
		}

		public void setHookId(String id) {
			hookId = id;
		}

		public abstract Object interceptModern(
				io.github.libxposed.api.XposedInterface.Chain chain) throws Throwable;

		public io.github.libxposed.api.ExceptionMode getExceptionMode() {
			return io.github.libxposed.api.ExceptionMode.DEFAULT;
		}

		@Override
		protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
			throw new UnsupportedOperationException(
					"ModernHook dispatches via interceptModern");
		}
	}

	/**
	 * @hide Proceed step handed to modern chains: continues the shared
	 * dispatch at the next hook (or the original implementation).
	 */
	public interface HookNext {
		Object proceed(Object[] args) throws Throwable;

		Object proceedWith(Object thisObject, Object[] args) throws Throwable;
	}

	// LSPlant changed: per-method dispatch lives here (single native
	// replacement runs the full before/original/after chain inline, so no
	// CallFrame pairing needed). Same package => same access rights the
	// the old engine Handler had.
	/** @hide */
	/**
	 * Invokes a hooked method/constructor through the shared chain,
	 * skipping callbacks with priority higher than {@code maxPriority}
	 * (uplink for {@code Invoker.Type.Chain}; FULL includes everything).
	 * Used by API-100/101/102 {@code getInvoker()} without re-hooking.
	 */
 public static Object invokeWithMaxPriority(Member method, Object thisObject,
			Object[] args, int maxPriority) throws Throwable {
		CopyOnWriteSortedSet<XC_MethodHook> callbacks;
		synchronized (sHookedMethodCallbacks) {
			callbacks = sHookedMethodCallbacks.get(method);
		}
		if (callbacks == null) {
			throw new IllegalStateException("No hooks (and no original) for " + method);
		}
		// Snapshot + locate this member's dispatcher for the backup.
		LSPlantDispatcher probe = findDispatcher(method);
		if (probe == null) {
			throw new IllegalStateException("LSPlant dispatcher missing for " + method);
		}
		return probe.invokeThrough(method, thisObject, args, maxPriority);
	}

	private static synchronized LSPlantDispatcher findDispatcher(Member method) {
		// Dispatchers are created per hooked member in hookProvider.hook;
		// keep a small side table here to serve invokers.
		return dispatcherTable.get(method);
	}

	private static final java.util.Map<Member, LSPlantDispatcher> dispatcherTable =
			new java.util.WeakHashMap<>();

	static synchronized void trackDispatcher(Member method, LSPlantDispatcher d) {
		dispatcherTable.put(method, d);
	}

	public static final class LSPlantDispatcher {
		private final Member method;
		private final boolean isStatic;
		private final CopyOnWriteSortedSet<XC_MethodHook> callbacks;
		private volatile Object backup;
		private final Method callbackMethod;
		public LSPlantDispatcher(Member method, CopyOnWriteSortedSet<XC_MethodHook> callbacks) {
			this.method = method;
			boolean stat;
			try {
				stat = Modifier.isStatic(method.getModifiers());
			} catch (Throwable t) {
				stat = false;
			}
			this.isStatic = stat;
			this.callbacks = callbacks;
			Method cb;
			try {
				cb = LSPlantDispatcher.class.getDeclaredMethod("callback", Object[].class);
			} catch (Throwable t) {
				throw new IllegalStateException(t);
			}
			this.callbackMethod = cb;
		}

		public Method getCallbackMethod() {
			return callbackMethod;
		}

		public void attachBackup(Object backup) {
			this.backup = backup;
		}

		/** LSPlant replacement entry point. Signature must stay exactly this. */
		public Object callback(Object[] args) throws Throwable {
			Object[] callbacksSnapshot = callbacks.getSnapshot();

			MethodHookParam param = new MethodHookParam();
			param.method = method;
			Object[] raw = args != null ? args : new Object[0];
			if (isStatic) {
				param.thisObject = null;
				param.args = raw;
			} else {
				param.thisObject = raw.length > 0 ? raw[0] : null;
				Object[] params = new Object[Math.max(0, raw.length - 1)];
				if (raw.length > 1) {
					System.arraycopy(raw, 1, params, 0, raw.length - 1);
				}
				param.args = params;
			}

			try {
				dispatchAt(0, callbacksSnapshot, param,
						io.github.libxposed.api.XposedInterface.PRIORITY_HIGHEST);
			} catch (Throwable t) {
				param.setThrowable(t);
			}

			if (param.hasThrowable()) {
				throw param.getThrowable();
			}
			return param.getResult();
		}


		/**
		 * Recursive shared dispatch. Classic hooks keep exact legacy
		 * semantics (before → downstream → after, reverse order, swallowed
		 * after-exceptions restore prior state, thrown befores degrade to
		 * result-null and continue). Modern hooks receive a Chain whose
		 * proceed() continues at {@code index + 1}; their return value IS
		 * the result (around-style). ExceptionMode: DEFAULT and PROTECTIVE
		 * skip a throwing hooker (logged) and continue downstream unless it
		 * already proceeded; PASSTHROUGH records the exception as the call
		 * outcome. Callbacks with priority above {@code maxPriority} are
		 * skipped entirely (Invoker.Type.Chain); FULL includes everything.
		 */
		private void dispatchAt(int index, Object[] snapshot, MethodHookParam param,
				int maxPriority) throws Throwable {
			if (index >= snapshot.length) {
				try {
					Object result = invokeOriginalNow(param);
					param.setResult(result);
					param.returnEarly = false;
				} catch (Throwable t) {
					param.setThrowable(t);
				}
				return;
			}
			Object cb = snapshot[index];
			int prio;
			try {
				prio = ((XC_MethodHook) cb).priority;
			} catch (Throwable ignored) {
				prio = io.github.libxposed.api.XposedInterface.PRIORITY_DEFAULT;
			}
			if (prio > maxPriority) {
				dispatchAt(index + 1, snapshot, param, maxPriority);
				return;
			}
			if (cb instanceof ModernHook) {
				final ModernHook mh = (ModernHook) cb;
				final int nextIndex = index + 1;
				final int chainMax = maxPriority;
				io.github.libxposed.api.XposedModule.ChainImpl chain =
						new io.github.libxposed.api.XposedModule.ChainImpl(
								method, param.thisObject,
								param.args == null ? new Object[0] : param.args.clone(),
								new HookNext() {
									@Override
									public Object proceed(Object[] nextArgs) throws Throwable {
										return proceedWith(param.thisObject, nextArgs);
									}

									@Override
									public Object proceedWith(Object thisObject, Object[] nextArgs)
											throws Throwable {
										Object[] savedArgs = param.args;
										Object savedThis = param.thisObject;
										if (nextArgs != null) {
											param.args = nextArgs;
										}
										if (thisObject != null || isStatic) {
											param.thisObject = thisObject;
										}
										// A downstream proceed() restarts the
										// chain fresh: a classic before above
										// that set returnEarly must not mute
										// the rest of the dispatch.
										param.returnEarly = false;
										try {
											dispatchAt(nextIndex, snapshot, param, chainMax);
										} finally {
											if (nextArgs != null) {
												param.args = savedArgs;
											}
											param.thisObject = savedThis;
										}
										if (param.hasThrowable()) {
											throw param.getThrowable();
										}
										return param.getResult();
									}
								});
				try {
					Object result = mh.interceptModern(chain);
					param.setResult(result);
				} catch (Throwable t) {
					io.github.libxposed.api.ExceptionMode mode =
							io.github.libxposed.api.ExceptionMode.DEFAULT;
					try {
						mode = mh.getExceptionMode();
						if (mode == null) mode = io.github.libxposed.api.ExceptionMode.DEFAULT;
					} catch (Throwable ignored) {
					}
					if ((mode == io.github.libxposed.api.ExceptionMode.DEFAULT
							|| mode == io.github.libxposed.api.ExceptionMode.PROTECTIVE)
							&& !chain.proceeded) {
						XposedBridge.log("Protected hooker threw, continuing chain: " + t);
						dispatchAt(nextIndex, snapshot, param, chainMax);
					} else {
						// PASSTHROUGH (or post-proceed protective):
						// record as the call outcome instead of unwinding —
						// outer classic hooks still run their afterHookedMethod,
						// outer modern hooks still observe it via
						// proceed()'s hasThrowable check.
						param.setThrowable(t);
					}
				}
				return;
			}
			XC_MethodHook hook = (XC_MethodHook) cb;
			try {
				hook.beforeHookedMethod(param);
			} catch (Throwable t) {
				XposedBridge.log(t);
				param.setResult(null);
				param.returnEarly = false;
			}
			if (!param.returnEarly) {
				dispatchAt(index + 1, snapshot, param, maxPriority);
			}
			Object lastResult = param.getResult();
			Throwable lastThrowable = param.getThrowable();
			try {
				hook.afterHookedMethod(param);
			} catch (Throwable t) {
				XposedBridge.log(t);
				if (lastThrowable == null) {
					param.setResult(lastResult);
				} else {
					param.setThrowable(lastThrowable);
				}
			}
		}

		private void dispatchAt(int index, Object[] snapshot, MethodHookParam param)
				throws Throwable {
			dispatchAt(index, snapshot, param,
					io.github.libxposed.api.XposedInterface.PRIORITY_HIGHEST);
		}

		/**
		 * Entry for {@link XposedBridge#invokeWithMaxPriority}: same shared
		 * dispatch, starting at the head of the chain with a priority cap.
		 */
	 Object invokeThrough(Member ignored, Object thisObject, Object[] args,
				int maxPriority) throws Throwable {
			MethodHookParam param = new MethodHookParam();
			param.method = method;
			param.thisObject = thisObject;
			param.args = args != null ? args : new Object[0];
			try {
				dispatchAt(0, callbacks.getSnapshot(), param, maxPriority);
			} catch (Throwable t) {
				param.setThrowable(t);
			}
			if (param.hasThrowable()) {
				throw param.getThrowable();
			}
			return param.getResult();
		}

		private Object invokeOriginalNow(MethodHookParam param) throws Throwable {
			Object b = backup;
			if (b == null) {
				throw new IllegalStateException("LSPlant backup missing for " + method);
			}
			try {
				if (b instanceof Constructor) {
					// Constructor backups only serve newInstanceOrigin
					// (thisObject == null). LSPlant 6.4 returns a Method
					// backup body for <init> hooks, which initializes the
					// existing thisObject via Method.invoke below.
					if (param.thisObject == null) {
						return ((Constructor<?>) b).newInstance(param.args);
					}
					XposedBridge.log("Constructor backup invoked with non-null"
							+ " thisObject for " + method
							+ " — refusing to create a second instance");
					throw new IllegalStateException(
							"Cannot invoke <init> backup on existing instance: " + method);
				}
				return ((Method) b).invoke(param.thisObject, param.args);
			} catch (java.lang.reflect.InvocationTargetException e) {
				throw e.getCause() != null ? e.getCause() : e;
			}
		}
	}

	/** @hide */
	public static final class CopyOnWriteSortedSet<E> {
		// LSPlant changed: Use EMPTY_OBJECT_ARRAY
		private transient volatile Object[] elements = XposedBridge.EMPTY_OBJECT_ARRAY;

		@SuppressWarnings("UnusedReturnValue")
		public synchronized boolean add(E e) {
			int index = indexOf(e);
			if (index >= 0)
				return false;

			Object[] newElements = new Object[elements.length + 1];
			System.arraycopy(elements, 0, newElements, 0, elements.length);
			newElements[elements.length] = e;
			Arrays.sort(newElements);
			elements = newElements;
			return true;
		}

		@SuppressWarnings("UnusedReturnValue")
		public synchronized boolean remove(E e) {
			int index = indexOf(e);
			if (index == -1)
				return false;

			Object[] newElements = new Object[elements.length - 1];
			System.arraycopy(elements, 0, newElements, 0, index);
			System.arraycopy(elements, index + 1, newElements, index, elements.length - index - 1);
			elements = newElements;
			return true;
		}

		private int indexOf(Object o) {
			for (int i = 0; i < elements.length; i++) {
				if (o.equals(elements[i]))
					return i;
			}
			return -1;
		}

		public Object[] getSnapshot() {
			return elements;
		}
	}
}
