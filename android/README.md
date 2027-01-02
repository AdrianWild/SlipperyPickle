# SlipperyPickle for Android

The Android version of SlipperyPickle. What the tool does, how it identifies devices and the
research behind it are in the [main README](../README.md); this page covers only what is specific to
Android.

On a phone it listens for nearby Bluetooth devices, tracker tags and Wi-Fi access points.

It runs on an ordinary, unrooted phone. On a **rooted** phone it can also hear other devices'
Wi-Fi, using the phone's own Wi-Fi chip where the driver allows it or a USB-C Wi-Fi adapter (see
[Wi-Fi listening on rooted phones](#wi-fi-listening-on-rooted-phones)).

**Passive by default.** The app only listens, and it has no internet permission. The
active tools (Ring and Read info for tracker tags, Probe for Bluetooth devices) are included but
locked: they appear only after you switch **Active mode** on under More, it switches off again at
every launch, and each one connects to a single device only when you tap it and confirm.

| Radar | Device / Find | Report |
|---|---|---|
| ![Radar](docs/img/radar.png) | ![Device](docs/img/device.png) | ![Report](docs/img/report.png) |

| Wi-Fi switch | Wi-Fi device details | Apple device details |
|---|---|---|
| ![Wi-Fi switch](docs/img/wifi-switch.png) | ![Wi-Fi device](docs/img/device-wifi.png) | ![Apple device](docs/img/device-apple.png) |

| Fast Pair accessory | Locate | Snapshots |
|---|---|---|
| ![Fast Pair](docs/img/device-fastpair.png) | ![Locate](docs/img/locate.png) | ![Snapshots](docs/img/snapshots.png) |

| More | See-through screen (50%) | About |
|---|---|---|
| ![More](docs/img/more.png) | ![See-through](docs/img/see-through.png) | ![About](docs/img/about.png) |

| Report: one device across snapshots | Report: Wi-Fi switch | Report: where a snapshot was taken |
|---|---|---|
| ![Report device](docs/img/report-device.png) | ![Report Wi-Fi](docs/img/report-wifi.png) | ![Snapshot location](docs/img/report-where.png) |

| Choosing a Wi-Fi radio |
|---|
| ![Radios](docs/img/radios.png) |

(The four Report pictures were taken on 0.14.0, the radio picture on 0.14.1 with a real adapter, the rest on 0.12.2. They show the built-in demo data, and every device in them is made up. The
Locate picture is the exception: a nearby device with simulated positions and a phone that did not
move, which is why it calls the estimate weak.)

## Install

1. Copy `build/SlipperyPickle.apk` to the phone (or `adb install -r build/SlipperyPickle.apk`).
2. Open it and allow installing from that source when Android asks.
3. Tap **Start scanning** and allow *Location*, *Nearby devices* and *Notifications*.
   Android only gives scan results to apps holding the first two; the app reads a position only in Locate, and with snapshots if you
   switch on *Save location with snapshots*.
   Location must also be switched on in the phone's quick settings.

Needs Android 8.0 or newer. To try every screen with made-up devices, switch on **Demo data** under *More*.

## Use

- **Radar**: live list, strongest signal first. The stripe on each row says what it is: amber for a
  tracker tag, blue for Bluetooth, purple for Wi-Fi. The four counts above the list are also the
  filter. A red card appears (with a notification and vibration) the first time a tag reports it is away
  from its owner. Tap a device for its details and a warmer/colder signal meter. The meter uses a
  steadied reading (the median of the last few) and adds a rough band: *very close*, *same room*,
  *nearby*, or *far or behind walls*. It is a band, not a distance.
- **Snapshot**: saves everything in view, clears the list, and asks for a place label.
- **Snapshots**: the session's snapshots, an auto-snapshot timer, and **Compare**. If Android ends
  the app, or you restart it, the session (when its last snapshot is under 12 hours old) and the
  timer setting come back.
- **Report**: fingerprints devices across snapshots. It looks like Radar: the same four tiles
  (Devices, Tags, Bluetooth, Wi-Fi) to filter by, the same All / Devices / Access points switch
  under the Wi-Fi tile, and one row per device recognised in 2 or more
  snapshots, with "seen in 3 of 4 snapshots" on the right where Radar shows signal. Tap a row for its
  fingerprint: which snapshots it was in and how strong, every address it used, what tied them
  together, and for Wi-Fi the fingerprint and the networks it asks for. Tap a snapshot in that
  list to see where it was taken and open the spot in the phone's map app (with a switch for
  the cellular radio above it, for when you run with it off and the map needs a connection. On a
  rooted phone it switches the cellular radio alone and leaves Wi-Fi and Bluetooth scanning on;
  otherwise it opens Android's airplane mode switch); this needs *More > Save
  location with snapshots* (off by default) to have been on when the snapshot was taken. The
  coordinates stay in the session folder on the phone and are not put in the shared report. It uses the same
  names as the Radar. A device with a factory address, a broadcast name, or any access point also
  shows whether it was seen in earlier sessions; one with a made-up address is marked "private addr",
  because it cannot be recognised in a later session.
- **More**: learn your own devices so they are hidden, clear saved data (including earlier
  sessions), Active mode, demo data.
- **Screen off**: Bluetooth keeps listening for tracker tags only (Android pauses wider Bluetooth
  scans), and Wi-Fi access points keep being scanned. Pausing and resuming brings back the Wi-Fi
  radios that were listening.
- **Active tools** (device screen, Active mode on): *Ring* asks a tag that is away from its owner to
  play a sound; *Read info* reads a tag's name, maker, model, firmware; *Probe* reads the same from
  any Bluetooth device plus its list of services.
- **What was read stays on the device.** The maker, model, firmware and service list read by
  *Probe* are shown on the device's screen while it stays in view, the model becomes the row title
  of a device with no name, and each read is appended to `probes.txt`. *Probe* also reads the
  appearance, serial number, hardware and software versions, system ID and product ID when offered,
  and keeps a layout fingerprint (every service and characteristic, after Celosia and Cunche 2019).
  The screen says whether a fingerprint points to one device or only to a type of device.
- **One device, several private addresses** (passive): when a Bluetooth device changes its private
  address, the new address is joined to the old one if the old one fell silent a few seconds
  earlier, stayed silent, and advertised the same kind of thing at the same rhythm (after Jouans et
  al. 2021). The device's screen lists its earlier addresses. It is an estimate and is less reliable
  when many devices are around.
- **Wi-Fi view**: with the Wi-Fi tile selected, a switch under it shows everything, devices only, or
  access points only.
- **More about a Wi-Fi device** (passive, Wi-Fi listening on): whether it has a network's password
  (it sends encrypted data to the access point) or only asked to join; a match against published
  iPhone and Galaxy signatures (Fenske et al. 2021, devices to 2020); what its private-address pattern
  says. Compare also treats two private addresses as one device when they share a fingerprint and ask
  for mostly the same networks (Bravenec et al. 2022). A second, more stable fingerprint (Robyns et al. 2017)
  leaves out the parts of a probe request that change from frame to frame, so the same device is
  recognised more often.
- **More about Apple and Microsoft Bluetooth devices** (passive): iPhone-family or Mac, and what the
  device said it was doing (rules from Martin et al. 2019; may be out of date on current iOS); a
  Windows device keeps its identity across address changes through its own beacon identifier
  (Celosia and Cunche 2019).
- **Find My sender check** (passive): a lost-item advert that does not come from a static random
  address is shown as "Find My broadcast - not a tag: a computer or phone" (after Chen et al. 2025).
- **Bluetooth Classic search** (More, Active mode on): one search of about 12 s. Devices that are
  discoverable answer with a factory address, name and class (headset, speaker, car audio, TV,
  computer); phones rarely are. Results stay on the list for ten minutes and go into snapshots as
  `BTC` records. *Read services* on such a device asks it for its list of services, without pairing.
- **Device type from a probe request** (passive, Wi-Fi listening on): each Wi-Fi device's screen
  shows a type signature built from its probe request (after Gentry and Pennarun, arXiv:1608.01725),
  the maker of its Wi-Fi chip, and its Wi-Fi generation. When the device's own maker appears in the
  probe, a device with a private address is labelled with it ("Apple device"), which the address
  alone cannot do.
- **Wi-Fi distance readout (RTT)**: an option that appears under Active mode. With it on, an access
  point that answers standard timing requests (802.11mc / 802.11az) offers *Measure distance*.
  Needs a phone with Wi-Fi RTT. Expect 1 to 2 m at best; see [the paper notes](../docs/PAPERS.md#wi-fi-distance-measurement-android-papers-assessed).
  Every access point's screen has a *Distance measurement* line saying whether it offers this; most
  home routers do not. It works on access points only, never on a Wi-Fi device, and not while the
  phone's own chip is a listening radio (an external adapter leaves it free). For a Wi-Fi device, the signal
  meter is the only closeness cue.
- Switching Active mode on shows one warning that active tools can be detected by an observer;
  after that the tools run from a single tap.

Files are kept in `Android/data/org.slipperypickle.android/files/slipperypickle/` (visible over USB,
removed when the app is uninstalled). Snapshot files use the same record format as the payload.

**Wi-Fi switch.** With the Wi-Fi tile chosen, a switch under the tiles shows All, Devices or Access
points, each with its count.

**What a device's screen adds.** Besides address, maker and signal, where the data allows:

- Wi-Fi devices: the fingerprint and a second, more stable one; *Signature matches* and *Address
  pattern* when a published pattern fits; *Network access* (has the password, sends unencrypted
  data, or asked to join).
- Bluetooth devices: the kind of address (static, resolvable, non-resolvable); earlier addresses the
  device was joined from; for Apple devices the kind (iPhone/iPad/Watch or Mac) and a state line from
  a 2019 rule that may be out of date; for Microsoft beacons the device kind; for Google Fast Pair
  accessories *In pairing mode* with the model ID, or *Not in pairing mode*.
- After an active Probe or Read services: *Offers*, a plain-word list of the services ("Battery
  level, Device information, Nest"), with the numbers on a second line.

These come from published research; `docs/PAPERS.md` in the combined repository lists each source.

**About.** Tapping the name at the top shows the version and the maker, ECLECTIC DESIGNS Inc.

**Locate (passive).** On a device's screen, *Locate* estimates where a tag, Bluetooth device, Wi-Fi
device or access point is. Walk to three or more spots around it, well apart and not in a line; at
each, stand still and tap *Mark this spot*. The app notes your GPS position and the averaged signal,
then shows a distance and compass direction from where you stand, how far off it may be, and a
north-up plot. It only listens. Your positions are used on that screen only and are not saved.
Expect "which part of the building or car park", not a pinpoint: it is built on signal strength,
which walls and reflections shift, and it needs a GPS position good to 30 m or better.

**Sorting the list.** On the Radar list, volume up sorts by signal and volume down by name; press
the same key again to reverse the order. On other screens the keys change the volume as usual.

**See-through screen.** *More > Screen* has a slider that makes the app partly transparent (up to 85%), so the
screen behind it shows through. Off by default; the choice is kept. Touches still go to the app.

## Wi-Fi listening on rooted phones

In normal use a phone's Wi-Fi cannot hear other devices' Wi-Fi traffic. A radio in listen-only
(monitor) mode can, and adds:

- Wi-Fi devices (phones, laptops and others), not just access points. A device with a factory
  address is named by its maker ("Apple device"), looked up from the first three bytes of the
  address in a table built into the app (IEEE registry, via the Wireshark manufacturer list).
  Most phones use a rotating address, which is made up and has no maker; those stay "Wi-Fi
  device", marked "private addr". Each row reads the same way: the thing's name or kind, then
  a short address, its kind ("Netgear AP", "Samsung device", "Apple AirTag") and what else is known
  ("on AP ...", "asks for ...", "Separated")
- the networks each device asks for, its 802.11 fingerprint and frame counter
- in Compare: a device that changes its address is linked across snapshots when it asks for the
  same uncommon network, or has the same uncommon fingerprint (the Pineapple payload's rules)

The phone must be rooted (Magisk, KernelSU or similar) and SlipperyPickle must be allowed root in
the root manager. Recent Magisk versions show no pop-up: tick SlipperyPickle under *Superuser > +*.
There are two radios it can use, separately or both at once (one of each):

**The phone's own Wi-Fi chip.** Qualcomm's phone Wi-Fi driver has a monitor mode that root can
switch on. Where the driver offers it, the chooser lists "This phone's Wi-Fi". No extra hardware is
needed, but the phone's Wi-Fi is switched off while listening, so there is no Wi-Fi internet and no
distance measurement (RTT) until you stop. Tested on one Qualcomm phone running Android 13.
Other Qualcomm phones may or may not have this enabled; phones with other Wi-Fi chips do not.

**A USB-C Wi-Fi adapter.** The phone's kernel needs the adapter's driver, so the adapter appears
as a second Wi-Fi interface. The app does not contain drivers. If the driver is an add-on file
(`<driver>.ko`, built for that phone's exact kernel) placed in `/data/local/tmp` or `Download`, the
chooser offers **Load the driver file**: the app copies it to a root-only folder
(`/data/adb/slipperypickle`) and loads it. A kernel forgets add-on drivers at every restart, so from
then on the app loads the stored copy again whenever the adapter is plugged in without a driver.
After a system update the file no longer fits the kernel and has to be rebuilt. How to build one:
[docs/DRIVERS.md](docs/DRIVERS.md). For Atheros AR9271 /
AR7010 adapters that driver is `ath9k_htc`. An OTG cable or hub may be needed, and phones give
limited power over USB. The phone's own Wi-Fi keeps working, and so does distance measurement
(RTT) to access points. Tested with an ALFA AWUS036ACH on one Android 13 phone, with the
driver built as an add-on module for that phone's kernel.

ALFA adapters, by the driver each needs:

| ALFA model | Chip | Driver | Notes |
|---|---|---|---|
| AWUS036ACM | MediaTek MT7612U | `mt76x2u` | 2.4 + 5 GHz; the best-documented choice on phone kernels |
| AWUS036ACHM | MediaTek MT7610U | `mt76x0u` | 2.4 + 5 GHz |
| AWUS036NHA | Atheros AR9271 | `ath9k_htc` | 2.4 GHz only |
| AWUS036NH / NEH | Ralink RT3070 | `rt2800usb` | 2.4 GHz only |
| AWUS036ACH / ACS, AWUS1900 | Realtek RTL88xxAU | `88XXau` (not part of Linux) | 2.4 + 5 GHz; the ACH is the one tested with this app |
| AWUS036AXML / AXM | MediaTek MT7921AU | `mt7921u` | needs kernel 5.18 or newer |

On phones with Google's common kernel (most phones since 2021), these drivers can be built as
add-on modules for the phone's exact kernel and loaded by root without replacing the kernel,
provided the kernel does not force module signing. ALFA adapters draw a lot of power: plan on a
powered hub. If an adapter the app recognises is plugged in but has no driver, the chooser says so
and names the driver it needs.

**Both together.** With an external adapter and the phone's own chip both listening, more
channels are covered at once. When you open a Wi-Fi row, the external adapter stays on that
device's channel and the phone's own chip keeps hopping, so the rest of the list stays fresh.
The two radios report different signal strengths for the same device (a high-gain adapter reads
stronger), so the meter is steadier with one radio.

**Use.** Start scanning, then *More > Wi-Fi listening > Choose Wi-Fi radios*. A radio you have chosen turns green and stays green while it listens; tap it again to stop. The choice is remembered: after
the app or the phone restarts, listening starts again with scanning (the stored driver is loaded
first if needed). Stopping a radio by hand forgets it. The app asks for
root and lists the radios it finds. Tap a radio to start it and tap it again to stop it; *Stop
listening* stops both. Each radio is switched to listen-only mode, hops channels, and is put back
to normal when stopped. It never transmits. If the app
is killed abruptly while the phone's own chip is listening, restart the phone to restore Wi-Fi.

**Walking toward a Wi-Fi device.** While a Wi-Fi row's screen is open, the listening radio stops
hopping and stays on that device's channel, so readings arrive much more often. Other channels are
not heard meanwhile; hopping resumes when you close the screen.

### Phones with root and adapter-driver support

This list is for the USB adapter route. Stock Android kernels do not include USB Wi-Fi drivers. The practical source of kernels that do is
the Kali NetHunter project, whose documentation says `ath9k_htc` (AR9271, AR7010) is supported "by
default in most, if not all, NetHunter kernels". Its kernel list covered 136 phone models when this
was written (December 2026). The models below are the ones whose entry in that list names
`ATH9K_HTC` or AR9271 explicitly, in the part of the list that could be read:

| Maker | Models |
|---|---|
| Google | Pixel 6a |
| OnePlus | 9, 9 Pro, 11 5G, Nord N30 5G |
| Samsung | Galaxy Note20 Ultra, Galaxy S10 5G |
| Xiaomi / Redmi | Redmi Note 8, Redmi Note 11 |
| Motorola | Moto G 5G (2024), Moto G Stylus 5G (2022) |
| Nothing | Phone (3) |
| Realme | 5 Pro, C15, C3 / Narzo 10A, Narzo 10 / 6i |
| Others | LG K20 Plus, Honor 9 Lite |

This is not a complete list and none of these phones has been tested with this app. Each kernel is
built for one phone model and one Android version, so check the current lists before buying:

- kernels and their features: https://nethunter.kali.org/kernels.html
- adapters and drivers: https://www.kali.org/docs/nethunter/wireless-cards/
- ready-made images: https://www.kali.org/get-kali/ (Mobile section)

Rooting usually means unlocking the bootloader, which wipes the phone, and some banking and
payment apps refuse to run on a rooted phone.

## Build and test

    sh tests/run_tests.sh   # needs a JDK, awk, python3
    sh build.sh             # needs a JDK and the Android SDK (build-tools + one platform)

No Gradle and no downloaded libraries. See [docs/PORTING.md](docs/PORTING.md) for what carries
over from the Pineapple payload, what an unrooted phone cannot do, and what has and has not been
tested.
