# Porting notes: Pineapple payload -> Android

## What carries over

| Payload feature | Android |
|---|---|
| Tracker-tag rules (AirTag / Find My, SmartTag, Tile, Chipolo, Pebblebee, Google FMDN, DULT) | Same byte rules, ported to Java (`core/Decoder.java`) |
| `[separated]` and `[persistent]` tag states, first-sighting alert | Same, alert is a notification + vibration |
| Device type and OS family from Bluetooth adverts | Same |
| Snapshots, labels, auto snapshot, Compare, tag peak count | Same; snapshot files use the payload's record format |
| Known devices (learn, mark, hide), raw-address expiry | Same |
| Cross-session history | Same |
| Find (signal meter) | Same, passive |
| Wi-Fi access points | Yes, from Android's own scan (about one pass every 40 s) |

## What an unrooted phone cannot do

(The first item is lifted on a rooted phone with an external adapter; see the next section.)

- **Hear other devices' Wi-Fi.** Phone Wi-Fi chips do not expose monitor mode to apps. So no client
  devices over Wi-Fi, no probed-network lists, no 802.11 fingerprint, no sequence-number linking,
  and no Wi-Fi-to-Bluetooth pairing of one device. Wi-Fi on Android means access points and hotspots.
- **Scan Wi-Fi quickly.** Android limits a foreground app to 4 scans per 2 minutes.
- **Scan everything with the screen off.** Android pauses unfiltered Bluetooth scans when the screen
  turns off. The app then switches to a tag-only scan (which Android keeps running) and returns to a
  full scan when the screen comes on. Other Bluetooth devices and Wi-Fi are screen-on only.
- **Know the address type before Android 15.** Older versions do not say whether a Bluetooth address
  is public or random; the app then treats it as one that may rotate.

## Active tools (0.2.0)

Ring, Read info and Probe are ported in `android/ActiveTools.java`, the only code that opens a
Bluetooth connection. Same rules as the payload: off by default (and off again at every launch),
one device at a time, started by a tap and a confirmation. Ring supports AirTag (write `AF`), and
experimentally Find My tags, DULT tags and Pebblebee; Tile, Chipolo and SmartTag offer no non-owner
sound service. They need the extra `BLUETOOTH_CONNECT` permission (same "Nearby devices" prompt).

## Layout

    src/org/slipperypickle/core/      plain Java, no Android: Decoder, AdParser, Engine, Compare, Demo
    src/org/slipperypickle/android/   MainActivity (WebView + bridge), ScanService (foreground scan), App
    assets/index.html                 the whole screen; opened in a desktop browser it runs on preview data
    tests/                            reference.awk = the payload's rules verbatim; CoreTest.java

## Rooted mode with an external Wi-Fi adapter (0.4.0)

- `core/Wifi80211.java` reads captured frames (radiotap + 802.11): probe requests, beacons, data
  frames to an access point. The fingerprint text is the payload's rule; tests compare the two.
- `android/RootCapture.java` runs as root outside the app (`su` + `app_process`, no native code). It
  sets monitor mode and the channel by speaking nl80211 over netlink, reads frames from a packet
  socket, and prints one text line per fact. Closing its input restores the interface.
- `android/RootAdapter.java` asks for root, lists Wi-Fi interfaces from `/sys/class/net`, starts the
  helper on the chosen USB one, and feeds the engine. The phone's own addresses are read at that
  point and never listed as nearby devices.
- `core/Compare.java` links identities that ask for the same uncommon network (2 to 6 identities)
  or share an uncommon fingerprint (2 to 4), as the payload does.
- Not ported: Wi-Fi-to-Bluetooth pairing, hostnames from DHCP, sequence-number linking in Compare
  (the counter is shown per device only).

## Wi-Fi distance (0.3.0)

`android/WifiRange.java` uses Android's Wi-Fi RTT interface: five rounds to one access point, median
reported with the spread. It is an option under Active mode and needs `NEARBY_WIFI_DEVICES`.

## Test status (0.8.0)

Tested:
- Decoder gives the same result as the payload's awk rules on 6,000 generated adverts.
- 173 checks on the core (alerts, known devices, snapshots, Compare, history, session resume, demo feed,
  probe signature, Classic records, kept probe results).
- New in 0.8.0, run on the test phone with the ALFA AWUS036ACH:
  - Driver file: with the driver unloaded (as after a restart) the chooser found the file, **Load the
    driver file** copied it to the root-only store and loaded it; unloaded again, **Look again** loaded
    it from the store by itself. Not tried across a real restart.
  - Probe signature: private-address devices labelled "Apple device"; detail showed maker Apple, chip
    Broadcom, "Wi-Fi 6, 2 streams".
  - Bluetooth Classic search: found a laptop ("Computer") and a TV ("TV"); both saved as `BTC` records
    in a 215-record snapshot with 16 fields each.
  - Read services: returned a laptop's service list; kept on its screen and in `probes.txt`. Android
    sends an empty answer first, which the first build took for a failure (fixed).
  - Not seen on the phone: a probe-named maker inside a snapshot (none of the 7 private-address
    devices in that snapshot sent a maker tag), and Probe results being kept for a Bluetooth LE
    device (same code as Read services; covered by unit tests only).
  - The signature text is checked against one example from the paper only; tag 255 is written our own way.
- In an Android 16 emulator: install, launch, every screen with demo data, permission prompts,
  foreground service start/stop, Wi-Fi scan result shown, Bluetooth scan registered, tag-only scan
  taking over with the screen off.

- Active mode: switch, confirmation, permission, and the Ring / Read info / Probe buttons and result
  sheet (with a stand-in for the connection).

- Wi-Fi distance: the option, the Measure button on an access point that advertises 802.11mc, and
  the "no RTT hardware" result on the emulator.

- Rooted mode: the fingerprint matches the payload's rule on generated probe requests; the capture
  helper was run as root in the emulator on a virtual Wi-Fi interface, where it switched the
  interface to monitor mode, reported an access point, a device's probe request and data frames,
  and restored the interface when stopped.

- On a real phone (Android 13), 0.4.1: Bluetooth devices and tags are
  received; the scan keeps delivering results past the phone's 5-minute continuous-scan limit
  because it is renewed every 4 minutes (0.4.0 went silent at 5 minutes on this phone).

- On the same phone, rooted with Magisk, 0.5.0: Wi-Fi listening with the phone's own Qualcomm chip.
  The chip switches to monitor mode, hops 19 channels on 2.4 and 5 GHz, and reports access points,
  probe requests (signal, frame counter, fingerprint, asked-for network) and devices using an
  access point. Stopping returns the chip to normal and switches Wi-Fi back on. Wi-Fi devices appear
  in the app's radar when started from the chooser. Staying on one channel on request was checked
  with the helper run directly: during the hold every frame came from that channel, and hopping
  resumed afterwards. Not yet checked from the app's device screen while listening.

- On the same phone, 0.6.0, with an ALFA AWUS036ACH (Realtek RTL8812AU): the adapter's driver was
  built as an add-on module for the phone's exact kernel and loaded by root, with no kernel
  replacement. The adapter appears as `wlan1`, the chooser lists it as EXT, and listening with it
  from the app shows Wi-Fi devices on the radar while the phone's own Wi-Fi stays connected. Run
  directly, the capture helper heard about 4,500 frames in 25 s on 19 frequencies across 2.4 and
  5 GHz, and put the adapter back to normal afterwards.

- On the phone, 0.7.1 then 0.7.2, a full pass over every screen with an ALFA AWUS036ACH attached:
  Radar counts and order, filters, detail screens, snapshots (manual and 10-minute auto, also with
  the screen off), Compare, the text and CSV reports, known list, demo data, pause and resume, both
  radios listening at once, and release of the adapter when the app is stopped. All snapshot files
  from these runs were checked record by record (16 fields, no duplicates, no own addresses).
  Findings from 0.7.1 fixed in 0.7.2:
  - This phone demoted an unfiltered Bluetooth scan as soon as 30 seconds after it started (180
    seconds at other times), and 0.7.1 took about 90 seconds to notice, so Bluetooth was silent most
    of the time. 0.7.2 restarts the scan within about 10 seconds of results stopping and learns the
    interval.
  - A stopped app lost its session; the Report used older names than the Radar; access points with
    made-up-looking addresses were always "new"; impossible signal readings (+10 dBm, -128 dBm)
    were stored; Wi-Fi was not scanned with the screen off.
  Still unverified on the phone: the channel-follow while a Wi-Fi row is open (no way to observe the
  tuned channel), and whether a tag that accepted Ring actually sounded.

- On the phone, 0.7.x, with Active mode on: Probe read a connectable device's GATT device-info
  (a Nest Protect: name, manufacturer NestLabs, model NEST-PROTECT, service UUIDs) and failed
  cleanly on a non-connectable Apple device; Read info read a Samsung SmartTag's name and services
  and reported the serial as owner-only; Ring reported no non-owner sound service for a SmartTag.

Not tested:
- **Both radios together**, and the "no driver" hint in the chooser. Whether switching the
  phone's Wi-Fi off for its own chip disturbs an external adapter is unknown.
- **Any other adapter or phone.** The driver module is specific to one kernel build.
- **A real Wi-Fi distance measurement.** The test phone supports Wi-Fi RTT, but no access point in
  range offered it.
- **A Ring that actually sounds a tag.** Ring was run on a Samsung SmartTag and correctly reported
  that SmartTags expose no non-owner sound service; an AirTag near its owner refuses the connection.
  No tag that accepts a stranger's sound command was on hand, so a confirmed chirp is still untested.
- Tag detection with a tag known to be separated, alert timing, and battery use.
- Built-in listening on any phone other than the one test phone; Android versions other than 13
  and 16; vendor battery savers that may stop the background service.


## New in 0.9.0

- **Joining private Bluetooth addresses** (Jouans et al. 2021): a new private address is joined to an
  old one that fell silent at most ten advertising intervals earlier and was not heard again; same
  maker and advert type; nearest advertising interval wins; a tie joins nothing. Decided 15 s after
  the new address appears. The old address leaves the list; the detail screen lists "Earlier
  addresses". An estimate, less reliable in crowds. Needs the advert's receive time in milliseconds
  (`ScanResult.getTimestampNanos`).
- **Find My sender check** (Chen et al. 2025): a lost-item advert from anything but a static random
  address is shown as "Find My broadcast - not a tag: a computer or phone", and saved with
  `[not-item]`. A sender set up with a static random address cannot be told apart. Not applied to the
  demo list.
- **Fuller Probe** (Celosia & Cunche 2019): also reads Appearance, Serial number, Hardware, Software,
  System ID and Product ID when present, and keeps a layout fingerprint (every service and
  characteristic with its properties). `probes.txt` lines now have 14 fields. The detail screen says
  whether a fingerprint points to one device or only to a type.
- Unit tests: 199 checks.
- On the phone (0.9.0, 15 minutes of scanning): one device's screen showed an earlier address joined
  by timing, an advertising interval of about 285 ms, and 15 minutes in view across both addresses.
  The Find My sender check and the fuller Probe read have not been seen on the phone.

## New in 0.10.0

- Shorter texts throughout; title letters turn as the green passes; empty extra Probe lines hidden.
- Wi-Fi view switch (All / Devices / Access points); state rows carry `ap`.
- Capture helper: `D` lines gain an encrypted flag, new `A` line for a request to join.
- Signature table (7 phone generations), address-pattern hints, join status, Apple kind and state,
  Microsoft beacon identity, and the extra Compare rule. 239 unit checks.
- Full phone pass of 0.9.0: `docs/QA-0.9.0.txt` (119 checks).
- Stable fingerprint (Robyns et al. 2017): a second Wi-Fi fingerprint ("T...") from the rate, HT, VHT
  and extended-capability tags plus which vendor and extension tags are present. Written after the
  first in the FP field as `F...+T...`; Compare uses both, under the same "few share it" rule. Records
  without it still work. The first fingerprint is unchanged and still matches the payload's rule.
- See-through screen (Android only, *More > Screen*): the window is translucent and the whole view is
  drawn at 100 down to 15% opacity, set with a slider; the status and navigation bars follow. Stored as `see=` in
  `state.txt`.
- On the phone (0.10.0): `docs/QA-0.10.0.txt`. Wi-Fi switch, turning title, both fingerprints in
  snapshots (16 fields kept), network-access line, Apple kind and state lines, see-through at each level.
  Not seen on the air during the test: a Microsoft beacon, an address-pattern match, "asked to join".

## New in 0.11.0

- Probe and Read services name what a device offers (`core/Services.java`: Bluetooth SIG service and
  company numbers, plus the Classic profiles). The numbers stay on a "Service numbers" line.
- Volume keys on the device list: up = by signal, down = by name; the same key again reverses.
  `MainActivity.dispatchKeyEvent` takes the keys only while the page says the list is showing.
- The chosen Wi-Fi radios are kept in the app's private `radios` file and started again with
  scanning after an app restart or update. Stopping a radio by hand forgets it.
- See-through screen is a slider, 0 to 85%.
- Title: only the S and the P turn, at full green.
- On the phone: `docs/QA-0.11.0.txt`.

## New in 0.12.0

- Locate (`core/Locate.java`, `android/Locator.java`): signal read at three or more marked spots, each
  with the phone's GPS position. Model `rssi = P0 - 10 n log10(d)` with n = 2.7; every position on a
  grid is scored by how well one power-at-one-metre (P0) explains all readings, with P0 softly held
  near -55 dBm (Bluetooth) or -40 dBm (Wi-Fi), give or take 8 dB. The stated error covers every
  position that fits within ordinary reading noise, plus the GPS error. Refuses spots closer together
  than 8 m or 1.5 times the GPS error; warns about spots in a line and about readings that barely
  change or do not agree. GPS runs only while the Locate screen is open; nothing is stored.
- Simulation (300 runs each, 2 to 4 dB noise, open-air fall-off): typical error 9 to 16 m; the stated
  range held the true position 80 to 94% of the time. With faster fall-off than assumed: 23 to 36 m
  and about 60 to 70%.
- On the phone: `docs/QA-0.12.0.txt` (76 checks). Locate was exercised with simulated positions fed
  to the phone's GPS interface, the phone itself not moving. It has not been walked outdoors.
- After a real phone restart the stored driver was reloaded and the remembered adapter started by
  itself when scanning was started (5 s).
- 0.12.1: "Fast Pair" line on a device's screen (`Decoder.fastPair`): service data FE2C of exactly
  three bytes is the model ID and means pairing mode; anything else means not in pairing mode
  (Duttagupta et al., S&P 2026). The app makes no statement about a unit's firmware. Checked on the
  phone with the demo accessory; no real Fast Pair advert was heard in the 90-second test.
- 0.12.2: header shows the maker's logo (`assets/eclectic-logo.png`) and "by ECLECTIC DESIGNS Inc.",
  as in ClearWhisper; tapping it opens an About sheet whose button opens the maker's site in the
  phone's browser. All screenshots retaken.
- 0.13.0: the Report screen is laid out like Radar (same tiles as filters, one row per device with
  "seen in N of M snapshots"). `Compare.Device` now carries `in` (snapshot numbers), `rssi` (strongest
  signal in each), `macs`, `fps`, `asks`, `why` and `ids` (every identifier recorded, as label/value
  pairs); the page renders the device sheet from `ids`. Android only. 284 unit checks;
  `docs/QA-0.13.0.txt`.
- 0.13.1: the Report has the same All / Devices / Access points switch under the Wi-Fi tile (its own
  setting, `rwfilter`), and the device sheet lists identifiers before the snapshots. Page only.
- 0.14.0: optional snapshot locations. `Engine.saveLoc` (state key `loc=`, off by default) and
  `Engine.Where`; when on, `labels.txt` gains a fifth field `lat,lon,accuracy` (absent otherwise, so
  the file is unchanged for the payload). `SnapWhere` listens for a position only while the setting
  is on and scanning runs (GPS every 5 s; a fix older than 2 minutes is not used). Bridge:
  `setSaveLoc`, `openMap` (geo: intent), `cellOff`, `setCell` (root: airplane mode with Wi-Fi and
  Bluetooth switched back on; without root, opens Android's airplane mode screen). Android only.
  289 unit checks; `docs/QA-0.14.0.txt`.

- 0.14.1: in *Choose Wi-Fi radios* a chosen radio's row is green (`.row.sel`) from the tap until it is
  stopped; `capPend` keeps it green for up to 8 s while the radio comes up. Page only.
  `docs/QA-0.14.1.txt`.
