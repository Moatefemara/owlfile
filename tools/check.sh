#!/bin/sh
# Type-checks the Android sources without the SDK. Usage: tools/check.sh <folder with android-all-16*.jar>
set -e
A=$(ls "$1"/android-all-16*.jar | head -1); mkdir -p robo/build/r build/chk
aapt2 compile --dir app/src/main/res -o build/chk/res.zip
sed 's|<manifest |<manifest package="com.owlfile.app" |' app/src/main/AndroidManifest.xml > build/chk/m.xml
aapt2 link -I "$(ls "$1"/framework-res.apk 2>/dev/null || echo "$A")" --manifest build/chk/m.xml --min-sdk-version 26 --target-sdk-version 34 --java robo/build/r -o build/chk/base.apk build/chk/res.zip
gradle -q -Pframe="$1" :robo:compileKotlin 2>&1 | grep -E '^(e|w):|BUILD|wrong|resolve|went' || echo "types ok"
