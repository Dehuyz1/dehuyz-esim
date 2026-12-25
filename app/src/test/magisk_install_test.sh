#!/usr/bin/env bash
# Runs the module's customize.sh against fake phones (stub commands), no device needed.
# Usage: bash app/src/test/magisk_install_test.sh
src=$(cd "$(dirname "$0")/../../magisk" && pwd)
fail=0

t() { # name | env assignments | metamodule state (none/ok/disable/remove) | pm exit code | expected text | expect install (yes/no)
  d=$(mktemp -d)
  mkdir -p "$d/bin" "$d/tmp" "$d/adb/modules" "$d/mod/system/system_ext/priv-app/App"
  : > "$d/mod/system/system_ext/priv-app/App/App.apk"
  for f in customize.sh functions.sh uninstall.sh; do
    sed -e "s|/data/adb|$d/adb|g" -e 's/{APP_NAME}/App/g; s/{PKG_NAME}/app.id/g; s/{SUPPORT_URL}/url/g' "$src/$f" > "$d/mod/$f"
  done
  printf '#!/bin/sh\necho "PM $*"\n[ "$1" = install ] && exit %s\nexit 0\n' "$4" > "$d/bin/pm"
  printf '#!/bin/sh\n' | tee "$d/bin/am" > "$d/bin/sleep"
  chmod +x "$d"/bin/*
  if [ "$3" != none ]; then
    mkdir "$d/adb/modules/meta"
    echo metamodule=1 > "$d/adb/modules/meta/module.prop"
    [ "$3" = ok ] || touch "$d/adb/modules/meta/$3"
  fi
  out=$(env -u KSU -u APATCH PATH="$d/bin:$PATH" MODPATH="$d/mod" TMPDIR="$d/tmp" BOOTMODE=true API=33 $2 bash -c '
    ui_print() { echo "$1"; }
    abort() { echo "$1"; echo ABORTED; exit 1; }
    . "$MODPATH/customize.sh"
    echo FINISHED' 2>&1)
  got=no; grep -q FINISHED <<<"$out" && got=yes
  if grep -qF -- "$5" <<<"$out" && [ $got = "$6" ] && ! grep -q "expected" <<<"$out"; then
    echo "ok   $1"
  else
    echo "FAIL $1"; sed 's/^/     /' <<<"$out"; fail=1
  fi
  rm -rf "$d"
}

KSU3="KSU=true KSU_VER_CODE=32179"
t "Magisk"                         "MAGISK_VER_CODE=28000"          none    0 "PM install"          yes
t "Android 11 refused"             "API=30 MAGISK_VER_CODE=28000"   none    0 "Android 12"          no
t "recovery refused"               "BOOTMODE=false"                 none    0 "root manager app"    no
t "KernelSU too old"               "KSU=true KSU_VER_CODE=11183"    none    0 "v0.6.6"              no
t "KernelSU before 3.0"            "KSU=true KSU_VER_CODE=12000"    none    0 "PM install"          yes
t "KernelSU 3.0, no metamodule"    "$KSU3"                          none    0 "install a metamodule"  no
t "KernelSU 3.0, metamodule off"   "$KSU3"                          disable 0 "metamodule is turned off" no
t "KernelSU 3.0, metamodule going" "$KSU3"                          remove  0 "install a metamodule"  no
t "KernelSU 3.0, metamodule on"    "$KSU3"                          ok      0 "PM install"          yes
t "APatch with own mounting"       "APATCH=true APATCH_VER_CODE=11142" none 0 "PM install"          yes
t "APatch, no metamodule"          "APATCH=true APATCH_VER_CODE=11219" none 0 "install a metamodule"  no
t "APatch, metamodule on"          "APATCH=true APATCH_VER_CODE=11219" ok   0 "PM install"          yes
t "Android refuses the APK"        "MAGISK_VER_CODE=28000"          none    1 "Android refused"     no
exit $fail
