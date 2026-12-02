#!/bin/bash
# A small local builder for addon-hook into a DEX JAR.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

require_command() {
    local cmd="$1"
    if ! command -v "$cmd" >/dev/null 2>&1; then
        echo "Error: command '$cmd' not found. Please install it and retry."
        return 1
    fi
}

require_file() {
    local path="$1"
    local hint="$2"
    if [[ ! -f "$path" ]]; then
        echo "Error: file '$path' not found. $hint"
        return 1
    fi
}

require_dir() {
    local path="$1"
    local hint="$2"
    if [[ ! -d "$path" ]]; then
        echo "Error: directory '$path' not found. $hint"
        return 1
    fi
}

check_java_version() {
    local raw
    local version
    local major
    raw="$(java -version 2>&1 | head -n 1)"
    version="$(echo "$raw" | sed -E 's/.*version "([0-9]+).*/\1/')"
    if [[ ! "$version" =~ ^[0-9]+$ ]]; then
        echo "Error: could not determine Java version from string: $raw"
        return 1
    fi
    major="$version"
    if (( major < 11 )); then
        echo "Error: Java 11+ is required, current: $raw"
        return 1
    fi
}

check_environment() {
    local missing=0

    require_command java || missing=1
    require_command javac || missing=1
    require_command jar || missing=1
    require_command find || missing=1
    require_command sort || missing=1
    require_command tail || missing=1
    require_command sed || missing=1
    require_command head || missing=1

    if (( missing != 0 )); then
        echo "Hint: for Ubuntu/WSL, 'sudo apt install openjdk-17-jdk' is usually sufficient."
        return 1
    fi

    check_java_version || return 1
    return 0
}

resolve_d8_jar() {
    local local_d8="$SCRIPT_DIR/prebuild/sdk/d8.jar"
    local explicit_d8="${D8_JAR:-}"
    local sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
    local best_sdk_d8=""

    find_best_d8_in_root() {
        local root="$1"
        local candidate=""
        [[ -z "$root" || ! -d "$root/build-tools" ]] && return 0
        candidate="$(find "$root/build-tools" -type f \( -path "*/lib/d8.jar" -o -path "*/d8.jar" \) 2>/dev/null | sort -V | tail -n 1)"
        [[ -n "$candidate" ]] && echo "$candidate"
    }

    if [[ -n "$explicit_d8" && -f "$explicit_d8" ]]; then
        echo "$explicit_d8"
        return 0
    fi

    if [[ -f "$local_d8" ]]; then
        echo "$local_d8"
        return 0
    fi

    best_sdk_d8="$(find_best_d8_in_root "$sdk_root")"
    if [[ -z "$best_sdk_d8" ]]; then
        best_sdk_d8="$(find_best_d8_in_root "/home/leegar/android-sdk")"
    fi
    if [[ -n "$best_sdk_d8" ]]; then
        echo "$best_sdk_d8"
        return 0
    fi

    return 1
}

resolve_android_jar() {
    local local_android_jar="$SCRIPT_DIR/prebuild/android.jar"
    local explicit_android_jar="${ANDROID_JAR:-}"
    local sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
    local best_sdk_android_jar=""

    find_best_android_jar_in_root() {
        local root="$1"
        local candidate=""
        [[ -z "$root" || ! -d "$root/platforms" ]] && return 0
        candidate="$(find "$root/platforms" -type f -path "*/android-*/android.jar" 2>/dev/null | sort -V | tail -n 1)"
        [[ -n "$candidate" ]] && echo "$candidate"
    }

    if [[ -n "$explicit_android_jar" && -f "$explicit_android_jar" ]]; then
        echo "$explicit_android_jar"
        return 0
    fi

    if [[ -f "$local_android_jar" ]]; then
        echo "$local_android_jar"
        return 0
    fi

    best_sdk_android_jar="$(find_best_android_jar_in_root "$sdk_root")"
    if [[ -z "$best_sdk_android_jar" ]]; then
        best_sdk_android_jar="$(find_best_android_jar_in_root "/home/leegar/android-sdk")"
    fi
    if [[ -n "$best_sdk_android_jar" ]]; then
        echo "$best_sdk_android_jar"
        return 0
    fi

    return 1
}

show_help() {
    echo "Builds an addon module into a DEX JAR without requiring full Android SDK."
    echo ""
    echo "Usage:"
    echo "  $(basename "$0") <ADDON_NAME> [PROJECT_PATH]"
    echo ""
    echo "Parameters:"
    echo "  ADDON_NAME      Addon name (without spaces). Looked up in release/,"
    echo "                  then tests/ when PROJECT_PATH is omitted."
    echo "  PROJECT_PATH    Project directory (if not specified, release/<ADDON_NAME>,"
    echo "                  tests/<ADDON_NAME>, ./<ADDON_NAME>, then current is used)"
    echo ""
    echo "Examples:"
    echo "  $(basename "$0") launcher_hooks"
    echo "  $(basename "$0") my_hook ./my_hook"
    echo ""
    echo "You can override paths via environment variables:"
    echo "  ANDROID_JAR=/path/to/android.jar D8_JAR=/path/to/d8.jar $(basename "$0") my_hook"
    echo ""
    echo "By default, the script takes files from prebuild/ first, and only then searches the SDK."
    exit 0
}

if [[ $# -lt 1 || "$1" == "-h" || "$1" == "--help" ]]; then
    show_help
fi

ADDON_NAME="$1"
if [[ "$ADDON_NAME" =~ [[:space:]] ]]; then
    echo "Error: addon name must not contain spaces: '$ADDON_NAME'"
    exit 1
fi

# If path is explicitly provided, use it.
# Otherwise look for the addon in release/ and tests/ (nested layout),
# then next to the script (legacy flat layout), then current.
if [[ $# -ge 2 ]]; then
    PROJECT_ROOT="$2"
elif [[ -d "$SCRIPT_DIR/release/$ADDON_NAME" ]]; then
    PROJECT_ROOT="$SCRIPT_DIR/release/$ADDON_NAME"
elif [[ -d "$SCRIPT_DIR/tests/$ADDON_NAME" ]]; then
    PROJECT_ROOT="$SCRIPT_DIR/tests/$ADDON_NAME"
elif [[ -d "$SCRIPT_DIR/$ADDON_NAME" ]]; then
    PROJECT_ROOT="$SCRIPT_DIR/$ADDON_NAME"
else
    PROJECT_ROOT="$SCRIPT_DIR"
fi

PROJECT_ROOT="$(cd "$PROJECT_ROOT" && pwd)"

SRC_DIR="$PROJECT_ROOT/src"
META_DIR="$PROJECT_ROOT/META-INF"
OUT_DIR="$PROJECT_ROOT/out"
BUILD_DIR="$PROJECT_ROOT/build"

ANDROID_JAR="$(resolve_android_jar || true)"
LSPLANT_XPOSED_JAR="$SCRIPT_DIR/prebuild/lsplant/pine-xposed.jar"
LSPLANT_CORE_JAR="$SCRIPT_DIR/prebuild/lsplant/pine-core.jar"
XPOSED_API_JAR="$SCRIPT_DIR/prebuild/xposed/api-82.jar"
CORE_SRC="$SCRIPT_DIR/prebuild/IAddonHook.java"

D8_JAR="$(resolve_d8_jar || true)"

echo "=== Building addon: $ADDON_NAME ==="

echo "  Checking environment..."
check_environment

require_dir "$META_DIR" "Expected a directory with META-INF/addon.json."
require_file "$META_DIR/addon.json" "Check the addon manifest."

# Detect settings-only addon (no Java sources)
SETTINGS_ONLY=false
if [[ ! -d "$SRC_DIR" ]] || [[ -z "$(find "$SRC_DIR" -name '*.java' 2>/dev/null)" ]]; then
    SETTINGS_ONLY=true
    echo "  Mode: settings-only (no Java sources, manifest-only JAR)"
else
    require_file "$CORE_SRC" "The file should be in prebuild/IAddonHook.java."
fi

if [[ "$SETTINGS_ONLY" == "false" ]]; then
    if [[ ! -f "$LSPLANT_XPOSED_JAR" ]]; then
        echo "  Warning: $LSPLANT_XPOSED_JAR not found (compilation may fail if using LSPlant/Xposed API)."
    fi
    if [[ ! -f "$LSPLANT_CORE_JAR" ]]; then
        echo "  Warning: $LSPLANT_CORE_JAR not found (compilation may fail if using LSPlant Core classes)."
    fi
    if [[ ! -f "$XPOSED_API_JAR" ]]; then
        echo "  Warning: $XPOSED_API_JAR not found (compilation may fail if using Xposed API)."
    fi

    if [[ ! -f "$D8_JAR" ]]; then
        echo "Error: d8.jar not found. Place it in prebuild/sdk/d8.jar or set D8_JAR=/path/to/d8.jar"
        exit 1
    fi

    if [[ ! -f "$ANDROID_JAR" ]]; then
        echo "Error: android.jar not found. Place it in prebuild/android.jar or set ANDROID_JAR=/path/to/android.jar"
        exit 1
    fi

    echo "  Using android.jar: $ANDROID_JAR"
    echo "  Using d8: $D8_JAR"
fi

rm -rf "$BUILD_DIR" "$OUT_DIR"
mkdir -p "$BUILD_DIR/dex" "$OUT_DIR"

if [[ "$SETTINGS_ONLY" == "true" ]]; then
    # Settings-only addon: package META-INF only, no classes.dex
    echo "  [1/1] Packaging settings-only JAR..."
    cd "$BUILD_DIR/dex"
    mkdir -p META-INF
    cp -r "$META_DIR/"* META-INF/
    jar -J-Dfile.encoding=UTF-8 cf "$OUT_DIR/$ADDON_NAME.jar" META-INF/
else
    mkdir -p "$BUILD_DIR/stubs" "$BUILD_DIR/classes"

    echo "  [1/4] Compiling IAddonHook..."
    # Keep bytecode within Java 11 (for min-api 26) and pass -parameters,
    # to avoid an old d8 bug on some synthetic parameters.
    javac -J-Dfile.encoding=UTF-8 -encoding UTF-8 --release 11 -parameters \
        -classpath "$ANDROID_JAR" \
        -d "$BUILD_DIR/stubs" \
        "$CORE_SRC"

    # Modern libxposed API 102 surface (io.github.libxposed.api) served by our
    # LSPlant engine. Compiled into throwaway stubs (compile-only, never
    # dexed — at runtime the classes resolve from the engine loader).
    # NOTE: stubs use --release 17 (not 11): the engine API surface uses
    # Java 17 language features (sealed interfaces, records). The stub
    # classes never ship in the addon JAR, and javac --release 11 reads
    # v61 stub classes from the classpath fine, so addon bytecode stays
    # Java 11 (min-api 26) as before.
    # Closed set: api + the engine classes it links against (legacy bridge,
    # Closed set: api + the engine classes it links against (legacy bridge,
    # LsplantBridge/RemotePrefs, callback types). XposedHelpers is skipped
    # (needs full-framework symbols); modern-API addons don't need it.
    # Needs pine jars on the classpath (legacy de.robv references).
    MODERN_API_SRC="$SCRIPT_DIR/../lsplant_engine/src"
    if [[ -d "$MODERN_API_SRC/io/github/libxposed/api" ]]; then
        echo "  [1b/4] Compiling modern libxposed API stubs..."
        MODERN_CP="$ANDROID_JAR"
        [[ -f "$LSPLANT_XPOSED_JAR" ]] && MODERN_CP="$MODERN_CP:$LSPLANT_XPOSED_JAR"
        [[ -f "$LSPLANT_CORE_JAR" ]] && MODERN_CP="$MODERN_CP:$LSPLANT_CORE_JAR"
        [[ -f "$XPOSED_API_JAR" ]] && MODERN_CP="$MODERN_CP:$XPOSED_API_JAR"
        : > "$BUILD_DIR/modern-sources.txt"
        for f in \
            "$MODERN_API_SRC/io/github/libxposed/api/XposedInterface.java" \
            "$MODERN_API_SRC/io/github/libxposed/api/XposedInterfaceWrapper.java" \
            "$MODERN_API_SRC/io/github/libxposed/api/XposedModule.java" \
            "$MODERN_API_SRC/io/github/libxposed/api/XposedModuleInterface.java" \
            "$MODERN_API_SRC/io/github/libxposed/api/ExceptionMode.java" \
            "$MODERN_API_SRC/org/pixel/customparts/manager/lsplant/LsplantBridge.java" \
            "$MODERN_API_SRC/org/pixel/customparts/manager/lsplant/LsplantEnvironment.java" \
            "$MODERN_API_SRC/org/pixel/customparts/manager/lsplant/LsplantXposed.java" \
            "$MODERN_API_SRC/org/pixel/customparts/manager/lsplant/RemotePrefs.java" \
            "$MODERN_API_SRC/org/pixel/customparts/core/IHookEnvironment.java" \
            "$MODERN_API_SRC/de/robv/android/xposed/XposedBridge.java" \
            "$MODERN_API_SRC/de/robv/android/xposed/XC_MethodHook.java" \
            "$MODERN_API_SRC/de/robv/android/xposed/XC_MethodReplacement.java" \
            "$MODERN_API_SRC/de/robv/android/xposed/IXposedHookLoadPackage.java" \
            "$MODERN_API_SRC/de/robv/android/xposed/IXposedHookZygoteInit.java" \
            "$MODERN_API_SRC/de/robv/android/xposed/IXposedHookInitPackageResources.java" \
            "$MODERN_API_SRC/de/robv/android/xposed/IXposedMod.java" \
            "$MODERN_API_SRC/android/content/res/XResources.java" \
            ; do
            [[ -f "$f" ]] && echo "$f" >> "$BUILD_DIR/modern-sources.txt"
        done
        for f in "$MODERN_API_SRC/de/robv/android/xposed/callbacks/"*.java; do
            [[ -f "$f" ]] && echo "$f" >> "$BUILD_DIR/modern-sources.txt"
        done
        for f in "$MODERN_API_SRC/io/github/libxposed/api/error/"*.java; do
            [[ -f "$f" ]] && echo "$f" >> "$BUILD_DIR/modern-sources.txt"
        done
        # Minimal host stub (compile-only, never dexed): XposedInterfaceWrapper
        # calls XposedModuleHost.noteDetached(Object). The real class lives in
        # the engine and is far too heavy to compile here; addons never load
        # this stub at runtime (engine loader wins).
        mkdir -p "$BUILD_DIR/host-stub/org/pixel/customparts/manager/lsplant"
        cat > "$BUILD_DIR/host-stub/org/pixel/customparts/manager/lsplant/XposedModuleHost.java" <<'EOF'
package org.pixel.customparts.manager.lsplant;
public final class XposedModuleHost {
    private XposedModuleHost() {}
    public static void noteDetached(Object key) {
        throw new UnsupportedOperationException("compile-only stub");
    }
}
EOF
        echo "$BUILD_DIR/host-stub/org/pixel/customparts/manager/lsplant/XposedModuleHost.java" >> "$BUILD_DIR/modern-sources.txt"
        javac -J-Dfile.encoding=UTF-8 -encoding UTF-8 --release 17 -parameters \
            -classpath "$MODERN_CP" \
            -d "$BUILD_DIR/stubs" \
            @"$BUILD_DIR/modern-sources.txt"
    else
        echo "  Warning: modern libxposed API sources not found (addons using io.github.libxposed.api will fail to compile)."
    fi

    echo "  [2/4] Compiling addon sources..."
    ADDON_CP="$ANDROID_JAR:$BUILD_DIR/stubs"
    [[ -f "$LSPLANT_XPOSED_JAR" ]] && ADDON_CP="$ADDON_CP:$LSPLANT_XPOSED_JAR"
    [[ -f "$LSPLANT_CORE_JAR" ]] && ADDON_CP="$ADDON_CP:$LSPLANT_CORE_JAR"
    [[ -f "$XPOSED_API_JAR" ]] && ADDON_CP="$ADDON_CP:$XPOSED_API_JAR"

    find "$SRC_DIR" -name "*.java" > "$BUILD_DIR/sources.txt"

    javac -J-Dfile.encoding=UTF-8 -encoding UTF-8 --release 11 -parameters \
        -classpath "$ADDON_CP" \
        -d "$BUILD_DIR/classes" \
        @"$BUILD_DIR/sources.txt"

    echo "  [3/4] Converting to DEX..."

    # d8 needs --lib android.jar for correct type resolution.
    D8_CP_ARGS=()
    [[ -f "$LSPLANT_XPOSED_JAR" ]] && D8_CP_ARGS+=(--classpath "$LSPLANT_XPOSED_JAR")
    [[ -f "$LSPLANT_CORE_JAR" ]]   && D8_CP_ARGS+=(--classpath "$LSPLANT_CORE_JAR")
    [[ -f "$XPOSED_API_JAR" ]]  && D8_CP_ARGS+=(--classpath "$XPOSED_API_JAR")

    # Feed d8 with a single jar, it's more stable for inner classes.
    CLASSES_JAR="$BUILD_DIR/classes_tmp.jar"
    (cd "$BUILD_DIR/classes" && jar -J-Dfile.encoding=UTF-8 cf "$CLASSES_JAR" .)

    java -Dfile.encoding=UTF-8 -cp "$D8_JAR" com.android.tools.r8.D8 \
        --lib "$ANDROID_JAR" \
        "${D8_CP_ARGS[@]}" \
        --output "$BUILD_DIR/dex" \
        --min-api 26 \
        "$CLASSES_JAR"

    echo "  [4/4] Packaging JAR..."
    cd "$BUILD_DIR/dex"

    mkdir -p META-INF
    cp -r "$META_DIR/"* META-INF/

    jar -J-Dfile.encoding=UTF-8 cf "$OUT_DIR/$ADDON_NAME.jar" classes.dex META-INF/
fi

echo "  Cleaning up build directory..."
rm -rf "$BUILD_DIR"

echo ""
echo "=== Done ==="
echo "  Result: $OUT_DIR/$ADDON_NAME.jar"
echo ""