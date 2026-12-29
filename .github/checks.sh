#!/bin/bash
# Checks what is really inside the built files, after all library manifests were merged.
set -u
dir=$1
tools="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
failed=0
fail() { echo "::error::$1"; failed=1; }

for apk in "$dir"/*.apk; do
  name=$(basename "$apk")
  badging=$("$tools/aapt2" dump badging "$apk")
  manifest=$("$tools/aapt2" dump xmltree --file AndroidManifest.xml "$apk")
  permissions=$(echo "$badging" | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" \
    | grep -v 'DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION' | sort | tr '\n' ' ')
  case "$name" in
    *play*) allowed="" ;;
    *) allowed="android.permission.INTERNET " ;;
  esac
  [ "$permissions" = "$allowed" ] || fail "$name permissions: '$permissions' (expected '$allowed')"
  echo "$badging" | grep -q "application-debuggable" && fail "$name is debuggable"
  echo "$badging" | grep -q "targetSdkVersion:'36'" || fail "$name does not target API 36"
  echo "$manifest" | grep -q "usesCleartextTraffic.*=false" || fail "$name allows cleartext traffic"
  # Exported components, with the permission that guards each one.
  exported=$(echo "$manifest" | awk '
    function out() { if (tag ~ /activity|service|receiver|provider/ && shared) print tag ":" name (perm ? " guarded by " perm : "") }
    /E: / { out(); tag=$2; name=""; perm=""; shared=0 }
    /android:name\(/ && name=="" { split($0,a,"\""); name=a[2] }
    /android:permission\(/ { split($0,a,"\""); perm=a[2] }
    /android:exported\(.*=true/ { shared=1 }
    END { out() }' | tr '\n' ';')
  echo "::notice::$name permissions: [${permissions}] exported: $exported"
  unguarded=$(echo "$exported" | tr ';' '\n' | grep -v 'guarded by android.permission.DUMP' | grep -v 'com.textstudio.app.MainActivity' | grep . || true)
  [ -z "$unguarded" ] || fail "$name unexpected exported component: $unguarded"
  # If the launcher activity is not listed, this check itself is broken.
  echo "$exported" | grep -q 'com.textstudio.app.MainActivity' || fail "$name: exported components could not be read"
  # 16 KB memory pages: required by Google Play for apps with native code.
  "$tools/zipalign" -c -P 16 4 "$apk" || fail "$name is not 16 KB zip-aligned"
  rm -rf /tmp/so && mkdir /tmp/so && unzip -qo "$apk" 'lib/*' -d /tmp/so 2>/dev/null
  libs=$(find /tmp/so -name '*.so' | grep -E 'arm64-v8a|x86_64' || true)
  for so in $libs; do
    for align in $(readelf -lW "$so" | awk '$1=="LOAD"{print $NF}'); do
      [ $((align)) -ge 16384 ] || fail "$name ${so#/tmp/so/} has $align page alignment"
    done
  done
  echo "::notice::$name native libraries checked for 16 KB pages: $(echo "$libs" | sed 's|/tmp/so/||' | tr '\n' ' ')"
done
for aab in "$dir"/*.aab; do
  jarsigner -verify "$aab" | grep -q "jar verified" || fail "$(basename "$aab") is not signed"
done
exit $failed
