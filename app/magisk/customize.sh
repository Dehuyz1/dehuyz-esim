source "$MODPATH/functions.sh"

APP_NAME="{APP_NAME}"
PKG_NAME="{PKG_NAME}"
TMP_FILE="$TMPDIR/$APP_NAME"

# All checks come before "pm install", so a refused installation leaves nothing behind.
[ "$BOOTMODE" = true ] || abort "! Please install from the root manager app, not from recovery !"
requires_api_level 31 "Android 12"
if [ "$APATCH" = true ]; then
  # Built-in mounting is still in APatch 11142 and gone in 11219, the next release
  [ "$APATCH_VER_CODE" -lt 11219 ] || requires_meta_module
elif [ "$KSU" = true ]; then
  requires_kernel_su 11184 "v0.6.6+"
  # KernelSU v3.0.0
  [ "$KSU_VER_CODE" -lt 32179 ] || requires_meta_module
fi

chmod u+x "$MODPATH/uninstall.sh"
cp "$MODPATH/system/system_ext/priv-app/$APP_NAME/$APP_NAME.apk" "$TMP_FILE"

if ! pm install -r "$TMP_FILE"; then
  ui_print "! INSTALL_FAILED_UPDATE_INCOMPATIBLE: this app is installed from another build. Uninstall it first."
  ui_print "! INSTALL_FAILED_VERSION_DOWNGRADE: a newer version is already installed."
  abort "! Android refused the app, see the message above. Nothing was changed. !"
fi
rm -f "$TMP_FILE"

pm grant "$PKG_NAME" android.permission.READ_PHONE_STATE
