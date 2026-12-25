# Installation

> Installing a system module always carries some risk. Back up your data first, and know how to turn modules off if the phone does not start (see [Troubleshooting](#troubleshooting)).

## 1. Check your phone

| Needed | How to check |
|---|---|
| Android 12 or later (SDK 31+) | `adb shell getprop ro.build.version.sdk` |
| Magisk 20.4+, KernelSU 0.6.6+ or APatch | Open the root manager app |
| KernelSU 3.0 and later: an enabled **metamodule** | Root manager → Modules. Without one, KernelSU does not mount files into the system. A common choice is [meta-overlayfs](https://github.com/KernelSU-Modules-Repo/meta-overlayfs). |
| An eSIM chip | Built in, or a removable eSIM card in the SIM tray |

No root? This app won't work, but [EasyEUICC](https://easyeuicc.org) might. It needs a removable card that allows it, and a phone with OMAPI:

```shell
adb shell pm has-feature android.hardware.se.omapi.uicc
```

`true` means the phone has OMAPI. With root, OMAPI is not required.

## 2. Install the module

1. [Build the module](../README.md#build), and copy `app/build/magisk/magisk-debug.zip` to the phone.
2. In the root manager, open **Modules → Install from storage** and pick the ZIP.
3. Reboot when it says it is done.
4. Open **Dehuyz eSIM**. The eSIMs on your card should be listed.

If a requirement is missing, the installation stops and says which one.

To update, install the newer ZIP the same way. The app itself is updated right away, the module folder with the next reboot.

**If you also use OpenEUICC,** disable one of the two. Both would register as the phone's eSIM manager.

## 3. Everyday use

- **Add:** tap **Add eSIM**, then scan the QR code, pick an image, paste or type the code, or get one from [your server](SERVER_API.md). The phone needs internet.
- **Switch:** tap ⋮ next to an eSIM and enable it. The previous one is turned off by itself. The signal is gone for a few seconds.
- **Rename:** two eSIMs from the same carrier often have the same name. Give each its own.
- **Delete:** switch to another eSIM first. A deleted eSIM can't be brought back, and most activation codes work only once.

### Keep one eSIM active

On removable cards, **never disable or delete the last active eSIM.** Without an active profile, some phones can't reach the card any more, and you would need a card reader to get it back. The app prevents this by default. Leave **Allow disabling / deleting active profile** off.

## Troubleshooting

| Problem | What to do |
|---|---|
| The removable card is not found | Turn on Settings → **Use TelephonyManager everywhere**, then reload the slots. |
| "Unknown SM-DP+ address" | Usually there is no internet. Connect to Wi-Fi and try again. |
| The server refuses the QR code | Most codes work once. Ask your carrier for a new one. |
| The app is missing after a reboot | Check that the module is enabled, and on KernelSU 3.0+ that the metamodule is enabled too. |
| The app is missing after a system update | Install the module again. |
| The phone does not start | Turn modules off with your root manager's safe mode (KernelSU: press volume down repeatedly while starting; Magisk: hold volume down). Then remove the module. |

## Uninstall

Remove the module in the root manager and reboot. The eSIMs stay on the card.
