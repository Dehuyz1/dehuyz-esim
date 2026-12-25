#!/usr/bin/env bash
requires_api_level() {
  [ "$API" -ge "$1" ] || abort "! This app needs $2 or later (SDK $1), this phone has SDK $API !"
}

requires_kernel_su() {
  local MIN_CODE="${1:-}"
  local VERSION="${2:-}"
  [ "$KSU_VER_CODE" -lt "$MIN_CODE" ] || return 0
  abort "! Please install KernelSU $VERSION !"
}

requires_meta_module() {
  local PROP MOD_DIR DISABLED
  for PROP in /data/adb/modules/*/module.prop; do
    [ -f "$PROP" ] || continue
    if grep -qE "^metamodule=(1|true)$" "$PROP"; then
      MOD_DIR=$(dirname "$PROP")
      [ -f "$MOD_DIR/remove" ] && continue
      [ -f "$MOD_DIR/disable" ] || return 0
      DISABLED=true
    fi
  done
  if [ "$DISABLED" = true ]; then
    ui_print "! Your metamodule is turned off. Enable it, reboot, then install this module again !"
  else
    ui_print "! Please install a metamodule first (for example meta-overlayfs), reboot, then install this module again !"
  fi
  ui_print "! The installation guide will open in 10 seconds !"
  sleep 10
  am start -a android.intent.action.VIEW -d "{SUPPORT_URL}" >/dev/null 2>&1
  abort "! Aborting !"
}
