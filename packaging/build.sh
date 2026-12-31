#!/usr/bin/env bash
# Builds Aftershock for the computer this runs on (macOS, Windows with Git Bash, or Linux). Needs a JDK 17 or newer; nothing is downloaded.
#   packaging/build.sh          the app in build/dist, with its own Java inside
#   packaging/build.sh jar      only build/app/aftershock.jar and the libraries beside it (java -jar build/app/aftershock.jar)
#   packaging/build.sh both JDK on an Intel Mac: the app for it in build/dist and the one for Apple silicon in build/dist-arm64.
#                               JDK is an unpacked macOS JDK for Apple silicon (its Contents/Home), of the same version as the one in use
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=1.0.0
rm -rf build
mkdir -p build/classes build/app
cp lib/*.jar build/app/
SEP=:; case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=';';; esac
CP=$(printf "%s$SEP" lib/*.jar)
javac --release 17 -encoding UTF-8 -cp "$CP" -d build/classes src/main/java/aftershock/*.java
cp -R src/main/resources/. build/classes/
printf 'Main-Class: aftershock.Main\nClass-Path: %s\n' "$(cd lib && echo *.jar)" > build/manifest.txt
jar --create --file build/app/aftershock.jar --manifest build/manifest.txt -C build/classes .
[ "${1:-}" = jar ] && exit 0

ICON=packaging/aftershock.png; MORE=()
case "$(uname -s)" in
  Darwin) ICON=packaging/aftershock.icns; MORE=(--mac-package-identifier io.github.arial-bold.aftershock --mac-package-name Aftershock);;
  MINGW*|MSYS*|CYGWIN*) ICON=packaging/aftershock.ico;;
esac
NEEDS=java.base,java.desktop,java.logging,jdk.unsupported,jdk.localedata,jdk.zipfs
LINK=(--strip-debug --no-header-files --no-man-pages --compress=2)
# pack OUTPUT [more jpackage options]
pack() {
  jpackage --type app-image --name Aftershock --app-version "$VERSION" --vendor "Arial-Bold" --description "Disaster Report (PS2) as C source" \
    --copyright "2026 Arial-Bold" --input build/app --main-jar aftershock.jar --main-class aftershock.Main --icon "$ICON" --dest "$1" \
    --java-options -XX:MaxRAMPercentage=70 --java-options -Dfile.encoding=UTF-8 "${MORE[@]+"${MORE[@]}"}" "${@:2}"
}
sign() {
  codesign --force --deep --sign - "$1"        # signed for this app only, not notarised by Apple
  codesign --verify --deep --strict "$1"
}
pack build/dist --add-modules "$NEEDS" --jlink-options "${LINK[*]}"
[ "$(uname -s)" = Darwin ] && sign build/dist/Aftershock.app

# The app for the other kind of Mac: Java for it is put together from its own JDK, and the small program that starts the app
# (jpackage has only the one for this computer) comes out of that JDK too.
if [ "${1:-}" = both ]; then
  OTHER=${2:?the JDK for the other kind of Mac}
  jlink --module-path "$OTHER/jmods" --add-modules "$NEEDS" "${LINK[@]}" --output build/runtime-other
  jmod extract --dir build/jpackage-other "$OTHER/jmods/jdk.jpackage.jmod"
  START=build/jpackage-other/classes/jdk/jpackage/internal/resources/jpackageapplauncher
  test -f "$START"
  pack build/dist-arm64 --runtime-image build/runtime-other
  if [ "$(uname -s)" = Darwin ]; then
    APP=build/dist-arm64/Aftershock.app
    cat "$START" > "$APP/Contents/MacOS/Aftershock"
    find "$APP" -type f \( -name '*.dylib' -o -path '*/MacOS/*' \) > build/programs.txt      # every one must be for Apple silicon
    grep -q libjvm.dylib build/programs.txt
    while IFS= read -r f; do
      kind=$(lipo -archs "$f")
      [ "$kind" = arm64 ] || { echo "$f is for $kind, not arm64"; exit 1; }
    done < build/programs.txt
    sign "$APP"
  else
    cat "$START" > build/dist-arm64/Aftershock/bin/Aftershock        # (only to try these steps out on Linux)
  fi
fi
ls build/dist*
