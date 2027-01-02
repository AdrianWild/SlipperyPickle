# Building a Wi-Fi adapter driver for your phone

A USB Wi-Fi adapter works with SlipperyPickle only when the phone's kernel has a driver for it. Stock
Android kernels have none, and the app ships none. This page shows how to build one as an add-on
module (`<driver>.ko`) that root can load without replacing the kernel.

The steps below were used once, for one phone and one adapter (see *Worked example*). Other phones
will differ in the details. Expect a few hours the first time.

## Before you start

You need:

- a rooted phone, with `adb` access from a computer
- a Linux machine or virtual machine (on a Mac, a Lima or UTM Debian VM works), with `clang`, `lld`,
  `make`, `bc`, `bison`, `flex`, `libssl-dev`, `libelf-dev` and `git`
- about 10 GB of disk space for the kernel source

Check that the phone can load add-on modules at all:

```sh
adb shell uname -r
adb shell su -c "zcat /proc/config.gz" | grep -E "CONFIG_MODULES=|MODULE_SIG_FORCE|MODVERSIONS|LOCALVERSION="
```

- `CONFIG_MODULES=y` is required.
- If `CONFIG_MODULE_SIG_FORCE=y`, the kernel refuses modules not signed by the phone maker, and this
  route does not work. You would need a replacement kernel instead (see the NetHunter list in the
  README).
- `CONFIG_MODVERSIONS=y` (usual on Android) means every kernel function the driver uses is checked by
  checksum when it loads. Step 3 deals with that.

## 1. Get the matching kernel source

The release string from `uname -r` names the source. Example:
`5.15.41-android13-8-00005-g779f29f1a22b-ab9196663`

- `5.15.41` is the kernel version, `android13` the branch of Google's common kernel.
- the hex after `g` (`779f29f1a22b`) is the exact commit.

```sh
git clone https://android.googlesource.com/kernel/common
cd common && git checkout 779f29f1a22b        # your commit
```

Phones older than Google's common kernel (roughly before 2021) need the maker's own source release
instead.

## 2. Configure the kernel tree like the phone

```sh
adb shell su -c "zcat /proc/config.gz" > phone.config
cp phone.config common/.config
cd common
make ARCH=arm64 LLVM=1 olddefconfig
make ARCH=arm64 LLVM=1 modules_prepare
```

Two settings to check by hand:

- **The release string.** `make ARCH=arm64 LLVM=1 kernelrelease` should match what the phone's own
  modules expect. Read that from any module on the phone:
  `adb shell su -c "modinfo /vendor_dlkm/lib/modules/cfg80211.ko" | grep vermagic`.
- **The wireless layer.** If the phone ships `cfg80211` as a module (look in
  `/vendor_dlkm/lib/modules` or `/vendor/lib/modules`), your tree must be configured the same way it
  was built. In the worked example the maker's `cfg80211.ko` was built with
  `CONFIG_NL80211_TESTMODE=y`, which the phone's `config.gz` did not show. Without it the driver
  loaded and then failed when registering the radio, because two structures had a different layout.

## 3. Provide the checksums

With `CONFIG_MODVERSIONS=y` the build needs a `Module.symvers` file listing each kernel function and
its checksum. A full kernel build produces one; that is the simple way:

```sh
make ARCH=arm64 LLVM=1 -j8 Image modules
```

Functions that come from the phone's own modules (for a Wi-Fi driver: everything in `cfg80211`) must
carry the checksums of the phone's copy. Pull that module and read them from it:

```sh
adb pull /vendor_dlkm/lib/modules/cfg80211.ko
llvm-nm cfg80211.ko | grep __crc_
```

Where a checksum differs from your build's, put the phone's value in `Module.symvers`.

## 4. Build the driver

In-kernel drivers (`mt76x2u`, `mt76x0u`, `ath9k_htc`, `rt2800usb`, `mt7921u`): switch them on as
modules in the tree (`make ARCH=arm64 LLVM=1 menuconfig`, under *Device Drivers > Network device
support > Wireless LAN*) and run `make ARCH=arm64 LLVM=1 modules`. These also need `mac80211`; if the
phone does not already ship it as a module, build and load that too. MediaTek and Atheros adapters
also need their firmware files in `/vendor/firmware` or another firmware path.

Out-of-tree drivers (Realtek `88XXau`):

```sh
git clone https://github.com/aircrack-ng/rtl8812au
cd rtl8812au
make ARCH=arm64 LLVM=1 KSRC=/path/to/common KCFLAGS="-Wno-error" -j8
```

Expect to patch the source. Android kernels do not export every function a desktop kernel does, and
some carry a newer wireless layer than their version number suggests.

## 5. Load it and hand it to the app

```sh
adb push 88XXau.ko /data/local/tmp/
adb shell su -c "insmod /data/local/tmp/88XXau.ko"
adb shell su -c "dmesg | tail -30"
adb shell ip link            # with the adapter plugged in, a new wlan1 should appear
```

Common failures, as `dmesg` reports them:

| Message | Meaning |
|---|---|
| `disagrees about version of symbol ...` | a checksum in `Module.symvers` does not match the phone (step 3) |
| `Unknown symbol ...` | the phone's kernel does not export that function; patch the driver to do without it |
| `version magic ... should be ...` | the release string differs (step 2) |
| `Required key not available` | the kernel insists on signed modules |
| loads, then a warning from `wiphy_register` | the wireless layer was configured differently (step 2) |

Once it loads, open SlipperyPickle: *More > Wi-Fi listening > Choose Wi-Fi radios > Load the driver
file*. The app copies the file from `/data/local/tmp` (or `Download`) to `/data/adb/slipperypickle`
and loads it again by itself after each restart.

The file fits one kernel build. After a system update, run `uname -r` again; if the string changed,
rebuild.

## Worked example: ALFA AWUS036ACH on an Android 13 phone

| | |
|---|---|
| Phone | A Qualcomm phone on Android 13, Google common kernel 5.15 |
| Kernel | `5.15.41-android13-8-00005-g779f29f1a22b-ab9196663` |
| Kernel source | Google common kernel, commit `779f29f1a22b5ceedd7765d6156e6d5adea1b2d2` |
| Adapter | ALFA AWUS036ACH (Realtek RTL8812AU) |
| Driver source | `aircrack-ng/rtl8812au` v5.6.4.2 |
| Build machine | Debian 12 VM, clang 14 |
| Module settings on the phone | `MODVERSIONS=y`, `MODULE_SIG=y`, `MODULE_SIG_FORCE` not set |

What had to change, all in [`drivers/rtl8812au-gki-android13-5.15.patch`](drivers/rtl8812au-gki-android13-5.15.patch)
(apply with `patch -p1` in the driver folder; the driver and the patch are GPL-2.0):

- `-Wno-stringop-overread` removed from the Makefile, because clang 14 rejects it.
- The kernel's wireless layer is a back-port from Linux 6.1, although the kernel says 5.15. The
  version checks in `ioctl_cfg80211.c` were pointed at 6.1.
- Functions the Android kernel does not export were worked around: `flush_signals`,
  `proc_get_parent_data`, and reading files from the kernel (`filp_open`, `kernel_read`,
  `kernel_write`).
- Two Android-only build switches in the Makefile were turned off.

What had to change in the kernel tree:

- `CFG80211=m` and `NL80211_TESTMODE=y`, to match the maker's `cfg80211.ko`. The layout was confirmed
  by reading the type information (`.BTF` section) inside that module.
- The build expected a symbol-list file `abi_symbollist.raw`; it was made from the `android/abi_gki_aarch64*`
  files in the tree.
- Checksums came from `android/abi_gki_aarch64.xml` and from the `__crc_` entries of the phone's
  `cfg80211.ko`.

Result: the module loads without warnings, the adapter appears as `wlan1`, and listening from the app
works with the phone's own Wi-Fi still connected.
