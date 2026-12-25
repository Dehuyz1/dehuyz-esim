# Installation

> Installing a system module always carries some risk. Back up your data first, and know how to turn modules off if the phone does not start (see [Troubleshooting](#troubleshooting)).

## 1. Check your phone

You need Android 12 or later (SDK 31+, check with `adb shell getprop ro.build.version.sdk`), an eSIM chip (built in, or a removable eSIM card in the SIM tray), and one of these root managers:

| Root manager | What to install first |
|---|---|
| Magisk 20.4+ | Nothing. Magisk does **not** need a metamodule. |
| KernelSU 0.6.6+ or a fork such as ReSukiSU, **before 3.0** | Nothing |
| KernelSU or a fork such as ReSukiSU, **3.0 and later** (version code 32179+) | A **metamodule**, then reboot |
| APatch up to 11142 | Nothing |
| APatch 11219 and later | A **metamodule**, then reboot |

Newer KernelSU and APatch versions leave mounting module files to a separate module, the metamodule. Without one, the app can't become a system app. A common choice is [meta-overlayfs](https://github.com/KernelSU-Modules-Repo/meta-overlayfs). It has to be enabled.

**What has been tested:** the module runs on one real phone with ReSukiSU (a KernelSU fork) and meta-overlayfs. For Magisk, older KernelSU and APatch, only the installer's checks have been tested, in a simulation. Nobody has confirmed it on a real phone with those yet.

No root? This app won't work, but [EasyEUICC](https://easyeuicc.org) might. It needs a removable card that allows it, and a phone with OMAPI:

```shell
adb shell pm has-feature android.hardware.se.omapi.uicc
```

`true` means the phone has OMAPI. With root, OMAPI is not required.

## 2. Get the module

**Easy: download it.** Get `dehuyz-esim-<version>.zip` from [Releases](https://github.com/Dehuyz1/dehuyz-esim/releases/latest). Do not unpack it. The release page lists its SHA-256, so you can check that the download is complete and unchanged:

| System | Command |
|---|---|
| Android (Termux), Linux | `sha256sum dehuyz-esim-<version>.zip` |
| macOS | `shasum -a 256 dehuyz-esim-<version>.zip` |
| Windows (PowerShell) | `Get-FileHash dehuyz-esim-<version>.zip` |

If the result is different, do not install the file. Download it again from the release page.

**Advanced: build it.** Follow [Build](../README.md#build), and copy `app/build/magisk/magisk-debug.zip` to the phone.

## 3. Install the module

Install the ZIP **from the app of your root manager**, with Android running:

- **Magisk:** Magisk app → **Modules** → **Install from storage** → pick the ZIP → **Reboot**
- **KernelSU, ReSukiSU, APatch:** manager app → **Module** → **Install** → pick the ZIP → **Reboot**

> **Do not flash the ZIP in recovery (TWRP) or with fastboot.** It is a root module, not a recovery package, and the installer refuses to run there.

After the reboot, open **Dehuyz eSIM**. The eSIMs on your card should be listed.

If a requirement is missing, the installation stops, says which one, and changes nothing.

To update, install the newer ZIP the same way. The app itself is updated right away, the module folder with the next reboot.

**If you also use OpenEUICC,** disable one of the two. Both would register as the phone's eSIM manager.

## 4. Everyday use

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
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The app is installed from a build with another key. Remove that module and reboot, wait until the app is gone, then install again. Your eSIMs stay on the card, notes in the app are lost. |
| The app is missing after a reboot | Check that the module is enabled, and on KernelSU 3.0+ or APatch 11219+ that the metamodule is enabled too. |
| The app is missing after a system update | Install the module again. |
| The phone does not start | Turn modules off with your root manager's safe mode (KernelSU: press volume down repeatedly while starting; Magisk: hold volume down). Then remove the module. |

## Uninstall

Remove the module in the root manager and reboot. The eSIMs stay on the card.
