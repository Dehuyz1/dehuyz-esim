# Dehuyz eSIM

An eSIM manager for Android. It lists, adds, switches, renames and deletes the eSIM profiles on your phone's eSIM chip, including removable eSIM cards that sit in the SIM tray.

This is a **modified version of [OpenEUICC](https://github.com/estkme-group/openeuicc)** and is not affiliated with or supported by its authors. Please don't report problems with this version to them.

## Features

- **See what is on the card:** provider, name, position, free space, and which eSIM is active.
- **Add an eSIM** by scanning a QR code, from an image or the clipboard, by typing the activation code, or [from your own server](docs/SERVER_API.md).
- **Switch** to another eSIM with one tap. If switching fails, the previous eSIM is restored.
- **Replace** the active eSIM: the new one is downloaded, activated and checked for a signal before the old one is deleted.
- **Rename and delete.** The active eSIM can't be deleted, so the card is not left without one.
- **Keep notes** per eSIM: phone number, order ID, activation code. These stay on the phone.
- English and Indonesian, light and dark theme.

## Requirements

- Android 12 or later
- Root with Magisk, KernelSU or APatch. The app has to be a system app to reach the eSIM chip.
- KernelSU 3.0+ and APatch 11219+ only: an enabled metamodule, such as [meta-overlayfs](https://github.com/KernelSU-Modules-Repo/meta-overlayfs). Magisk does not need one.
- An eSIM chip that follows the SGP.22 standard, built in or removable

Without root, try [EasyEUICC](https://easyeuicc.org), which works with removable cards that allow it.

So far this version has only been tested on one phone, with Android 16, a KernelSU-based root and a removable eSIM card. It has not been tried on a real phone with Magisk yet.

## Install

**Easy:** download the ZIP from [Releases](https://github.com/Dehuyz1/dehuyz-esim/releases/latest), install it as a module in the app of your root manager (not in recovery), and reboot. The [installation guide](docs/INSTALL.md) has the details and how to check the download.

**Advanced:** build the module yourself, as described below, and install it the same way.

## Build

You need JDK 21 or later, the Android SDK and the NDK.

```shell
git clone --recursive https://github.com/Dehuyz1/dehuyz-esim.git
cd dehuyz-esim
./gradlew :app:assembleDebugMagiskModule
```

The module ends up in `app/build/magisk/magisk-debug.zip`.

Run the tests with `./gradlew :app-common:testDebugUnitTest :app:testDebugUnitTest`, and the installer test with `bash app/src/test/magisk_install_test.sh`.

Your build is signed with your own key, so Android does not accept it as an update of the ZIP from Releases, or the other way round. Uninstall the one before you install the other.

The ZIP in Releases is made with `./gradlew :app:assembleReleaseMagiskModule`. For a release build, create `keystore.properties` in the root folder (never commit it):

```ini
storeType=JKS
storeFile=/path/to/android/keystore.jks
storePassword=my-store-password
keyPassword=my-password
keyAlias=my-key
unprivKeyPassword=my-unpriv-password
unprivKeyAlias=my-unpriv-key
```

## Documentation

- [Installation](docs/INSTALL.md)
- [Server API](docs/SERVER_API.md): hand out eSIMs from your own server
- From OpenEUICC: [deep links](docs/DEEP-LINK.md), [ARA-M](docs/ARA-M.md), [ATR](docs/ATR.md)

## Credits and license

Based on [OpenEUICC](https://github.com/estkme-group/openeuicc) ([upstream repository](https://gitea.angry.im/PeterCxy/OpenEUICC)), commit `a7287a3`. Modified in December 2026: new app name and package name, redesigned profile list and detail screens, adding from a server, replacing the active eSIM, notes, Indonesian translation, and other changes. Parts of the changes were written with the help of an AI assistant.

eSIM communication is done by [lpac](https://github.com/estkme-group/lpac), JSON by [cJSON](https://github.com/DaveGamble/cJSON).

Everything except `libs/lpac-jni` and `art/`:

```
Copyright 2022-2026 OpenEUICC contributors
Modifications Copyright 2026 the authors of this modified version

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation, version 3.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program; if not, write to the Free Software
Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
```

`libs/lpac-jni`:

```
Copyright (C) 2022-2026 OpenEUICC contributiors

This library is free software; you can redistribute it and/or
modify it under the terms of the GNU Lesser General Public
License as published by the Free Software Foundation, version 2.1.

This library is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
Lesser General Public License for more details.

You should have received a copy of the GNU Lesser General Public
License along with this library; if not, write to the Free Software
Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
```

`art/`: Courtesy of [Aikoyori](https://github.com/Aikoyori), CC NC-SA 4.0.

The full text of the GPL is in [LICENSE](LICENSE).
