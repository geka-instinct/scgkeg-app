#!/bin/sh
# Manual APK build pipeline (aapt2 -> aidl -> kotlinc -> d8 -> zipalign ->
# apksigner). The Gradle project in this repo is the canonical build; this
# script exists because the build sandbox blocks the loopback TCP the
# Gradle daemon needs. It produces the same debug APK from the same
# sources and dependencies.
#
# Required env: JAVA_HOME, ANDROID_SDK (with platforms/android-34 and
# build-tools/34.0.0), TOOLCHAIN (dir holding deps/ and kotlinc/).
set -eu

APP_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

# Version comes from the Gradle build file (single source of truth).
# GEKA's naming rule (2026-12-18): the APK filename always carries the
# version, dist/scgkeg-app-v<versionName>.apk. Fail loudly rather than
# ever producing an unversioned or mis-versioned APK.
GRADLE_FILE="$APP_DIR/app/build.gradle.kts"
VERSION_NAME=$(sed -n 's/.*versionName[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' \
    "$GRADLE_FILE" | head -n 1)
VERSION_CODE=$(sed -n 's/.*versionCode[[:space:]]*=[[:space:]]*\([0-9][0-9]*\).*/\1/p' \
    "$GRADLE_FILE" | head -n 1)
case "$VERSION_NAME" in
    ''|*[!0-9A-Za-z.+-]*)
        echo "ERROR: cannot read a valid versionName from $GRADLE_FILE" >&2
        exit 1 ;;
esac
case "$VERSION_CODE" in
    ''|*[!0-9]*)
        echo "ERROR: cannot read a valid versionCode from $GRADLE_FILE" >&2
        exit 1 ;;
esac
APK_NAME="scgkeg-app-v$VERSION_NAME.apk"
APK_OUT="$APP_DIR/dist/$APK_NAME"
echo "Building SCGKEG app v$VERSION_NAME (versionCode $VERSION_CODE) -> dist/$APK_NAME"
# Bilingual gate: every UI literal must have an Egyptian Arabic entry.
python3 "$APP_DIR/scripts/check-i18n.py"

: "${JAVA_HOME:?set JAVA_HOME}"
: "${ANDROID_SDK:?set ANDROID_SDK}"
: "${TOOLCHAIN:?set TOOLCHAIN}"
export PATH="$JAVA_HOME/bin:$PATH"

BT="$ANDROID_SDK/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_SDK/platforms/android-34/android.jar"
DEPS="$TOOLCHAIN/deps"
WORK="$APP_DIR/build/manual"
rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$APP_DIR/dist"

# 1. Extract classes.jar from the Shizuku AARs.
for a in api provider aidl shared; do
    mkdir -p "$WORK/aar-$a"
    (cd "$WORK/aar-$a" && unzip -qo "$DEPS/shizuku-$a.aar" classes.jar)
done
SHIZUKU_CP="$WORK/aar-api/classes.jar:$WORK/aar-provider/classes.jar:$WORK/aar-aidl/classes.jar:$WORK/aar-shared/classes.jar"

# 2. AIDL -> Java.
"$BT/aidl" -I"$APP_DIR/app/src/main/aidl" \
    -o"$WORK/gen" "$APP_DIR/app/src/main/aidl/com/geka/scgkeg/IShellService.aidl"

# 3. Resources + manifest + assets -> base APK, and generate R.java.
#    aapt2 wants a package attribute that AGP normally injects from the
#    Gradle namespace; inject it into a temp copy so the repo manifest
#    stays AGP-clean.
sed -e 's/<manifest /<manifest package="com.geka.scgkeg" /' \
    -e 's/\${applicationId}/com.geka.scgkeg/g' \
    "$APP_DIR/app/src/main/AndroidManifest.xml" > "$WORK/AndroidManifest.xml"
# aapt2 does not substitute Gradle manifest placeholders; a leftover
# ${applicationId} silently breaks the Shizuku provider authority.
if grep -q '\${' "$WORK/AndroidManifest.xml"; then
    echo "ERROR: unsubstituted manifest placeholder remains" >&2; exit 1
fi
"$BT/aapt2" compile --dir "$APP_DIR/app/src/main/res" -o "$WORK/res.zip"
"$BT/aapt2" link \
    -I "$ANDROID_JAR" \
    "$WORK/res.zip" \
    --manifest "$WORK/AndroidManifest.xml" \
    -A "$APP_DIR/app/src/main/assets" \
    --java "$WORK/gen" \
    --min-sdk-version 26 --target-sdk-version 34 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
    -o "$WORK/base.apk"

# 4. Kotlin + generated Java -> classes. kotlinc reads .java sources for
#    symbols but emits NO bytecode for them, so the AIDL stub (IShellService)
#    and R must be compiled with javac explicitly; without this step the
#    dex silently lacks IShellService$Stub and ShellUserService fails to
#    load on device with NoClassDefFoundError (v0.3.1 crash).
# 12 language tables make kotlinc heap-hungry; default heap OOMs.
JAVA_OPTS="${JAVA_OPTS:--Xmx2560m}" "$TOOLCHAIN/kotlinc/bin/kotlinc" \
    -classpath "$ANDROID_JAR:$SHIZUKU_CP:$DEPS/annotation-1.3.0.jar" \
    -jvm-target 17 \
    -d "$WORK/classes" \
    "$APP_DIR"/app/src/main/java/com/geka/scgkeg/*.kt \
    "$APP_DIR"/app/src/main/java/io/nayuki/qrcodegen/*.java \
    "$WORK"/gen/com/geka/scgkeg/*.java
# Vendored Nayuki QR encoder (MIT) is plain Java under src/main/java:
# kotlinc reads it for symbols but emits no bytecode, so javac must
# compile it explicitly or QrCode is missing on device
# (NoClassDefFoundError, same class as the v0.3.1 crash).
javac -cp "$ANDROID_JAR:$SHIZUKU_CP:$WORK/classes" \
    -d "$WORK/classes" \
    "$WORK"/gen/com/geka/scgkeg/*.java \
    "$APP_DIR"/app/src/main/java/io/nayuki/qrcodegen/*.java
for c in QrCode QrSegment BitBuffer DataTooLongException; do
    if [ ! -f "$WORK/classes/io/nayuki/qrcodegen/$c.class" ]; then
        echo "ERROR: io/nayuki/qrcodegen/$c.class missing after compile" >&2; exit 1
    fi
done
for c in IShellService 'IShellService$Stub' 'IShellService$Stub$Proxy' \
         ShellUserService R; do
    if [ ! -f "$WORK/classes/com/geka/scgkeg/$c.class" ]; then
        echo "ERROR: $c.class missing after compile" >&2; exit 1
    fi
done

# 5. Dex (app classes + Shizuku + annotation + kotlin-stdlib).
(cd "$WORK/classes" && zip -qr "$WORK/app-classes.jar" .)
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$WORK/dex" \
    "$WORK/app-classes.jar" \
    "$WORK/aar-api/classes.jar" "$WORK/aar-provider/classes.jar" \
    "$WORK/aar-aidl/classes.jar" "$WORK/aar-shared/classes.jar" \
    "$DEPS/annotation-1.3.0.jar" "$DEPS/kotlin-stdlib-1.9.24.jar"

# 5b. Assert the Shizuku UserService + AIDL classes really landed in the
#     dex as class definitions (a string reference is not proof).
DEXDUMP="$BT/dexdump"
for d in "$WORK"/dex/*.dex; do "$DEXDUMP" "$d"; done > "$WORK/dexdump.txt" 2>/dev/null
for c in 'Lcom/geka/scgkeg/ShellUserService;' \
         'Lcom/geka/scgkeg/IShellService;' \
         'Lcom/geka/scgkeg/IShellService$Stub;' \
         'Lio/nayuki/qrcodegen/QrCode;' \
         'Lio/nayuki/qrcodegen/QrSegment;' \
         'Lio/nayuki/qrcodegen/BitBuffer;'; do
    if ! grep -q "Class descriptor  : '$c'" "$WORK/dexdump.txt"; then
        echo "ERROR: $c not defined in dex" >&2; exit 1
    fi
done
echo "dex check OK: ShellUserService + IShellService + Stub + Nayuki QrCode defined"

# 5c. General form of the v0.3.1 crash: every app/Shizuku/Kotlin class the
#     dex references must also be DEFINED in it. A referenced-but-undefined
#     class loads fine until first touch, then kills the app on device with
#     NoClassDefFoundError. Fail the build instead.
grep "Class descriptor" "$WORK/dexdump.txt" | awk -F"'" '{print $2}' \
    | sort -u > "$WORK/dex-defined.txt"
grep -oE 'L(com/geka|io/nayuki|rikka|moe/shizuku|kotlin|kotlinx|androidx|org/jetbrains)[A-Za-z0-9/$]*;' \
    "$WORK/dexdump.txt" | sort -u > "$WORK/dex-referenced.txt"
MISSING=$(comm -23 "$WORK/dex-referenced.txt" "$WORK/dex-defined.txt")
if [ -n "$MISSING" ]; then
    echo "ERROR: classes referenced but not defined in dex:" >&2
    echo "$MISSING" >&2; exit 1
fi
echo "dex check OK: all referenced app/Shizuku/Kotlin classes are defined"

# 6. Package, align, sign (debug key in the toolchain dir, never committed).
#    Package EVERY dex d8 produced: zipping only classes.dex would silently
#    drop classes2.dex (and its classes) if the method count ever crosses
#    the single-dex limit.
cp "$WORK/base.apk" "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q "$WORK/unsigned.apk" ./*.dex)
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
KEYSTORE="$TOOLCHAIN/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android \
    --key-pass pass:android --out "$APK_OUT" \
    "$WORK/aligned.apk"
# Local convenience only: dist/scgkeg-app-debug.apk is a symlink to the
# versioned APK so old local paths keep working. The versioned name is
# the real artifact and the only name uploaded to Drive (same Drive file
# id replaced in place each release, renamed to the new version).
ln -sf "$APK_NAME" "$APP_DIR/dist/scgkeg-app-debug.apk"
# Verify what was actually produced: signature valid, and the
# packaged version matches the Gradle source of truth.
"$BT/apksigner" verify --verbose "$APK_OUT" >/dev/null
BADGING=$("$BT/aapt2" dump badging "$APK_OUT" | head -n 1)
echo "badging: $BADGING"
case "$BADGING" in
    *"versionCode='$VERSION_CODE'"*"versionName='$VERSION_NAME'"*) : ;;
    *) echo "ERROR: packaged version does not match $VERSION_NAME/$VERSION_CODE" >&2; exit 1 ;;
esac
echo "APK: $APK_OUT"
