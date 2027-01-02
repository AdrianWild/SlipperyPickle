# SlipperyPickle

**Perimeter device detection over Wi-Fi and Bluetooth.** SlipperyPickle shows which devices are
around a place, lets you take snapshots at different places or times, and reports the devices that
keep coming back. It identifies a *device*, not a MAC address, so a device that rotates its address
is still counted once.

There are two versions, built on the same decoding rules and the same snapshot format:

| Folder | Version | Runs on |
|---|---|---|
| [`pineapple/`](pineapple/) | v20261230 | Hak5 WiFi Pineapple Pager, as a payload (`payload.sh`) |
| [`android/`](android/) | 0.14.1 | Android 8.0 or newer; more with a rooted phone (its own Wi-Fi chip where supported, or a USB-C Wi-Fi adapter) |
| [`releases/`](releases/) | | Ready-to-use files for both: the APK, the payload script, checksums and release notes |

Each folder's README covers only what is specific to that platform: install, controls, settings and
its own limits. Everything that applies to the tool as a whole is on this page.

| Pineapple radar | Android radar | Android report |
|---|---|---|
| ![Pineapple radar](pineapple/docs/img/radar.png) | ![Android radar](android/docs/img/radar.png) | ![Android report](android/docs/img/report.png) |

| Android Wi-Fi switch | Android device details | Android see-through screen |
|---|---|---|
| ![Wi-Fi switch](android/docs/img/wifi-switch.png) | ![Device details](android/docs/img/device-wifi.png) | ![See-through](android/docs/img/see-through.png) |

| Android Locate | Android Fast Pair accessory | Android About |
|---|---|---|
| ![Locate](android/docs/img/locate.png) | ![Fast Pair](android/docs/img/device-fastpair.png) | ![About](android/docs/img/about.png) |

(Pineapple screenshots have device addresses blacked out; Android screenshots show built-in demo
data, and every device in them is made up.)

---

## What it does

- **Live radar** — a continuously refreshing list of nearby Wi-Fi and Bluetooth devices with signal
  strength. Each row is flagged `W` (Wi-Fi), `B` (Bluetooth) or `T` (tracker tag).
- **Snapshot** — saves everything currently in view, with the identity signals for each device, then
  clears the list. Snapshots can be labelled with a place and taken on a timer.
- **Compare** — correlates identities across all snapshots and reports the devices that were present
  more than once, tracker tags first, with how long each was present and how many earlier sessions
  it has appeared in.
- **Tracker tags** — recognises AirTags, Find My accessories, Samsung SmartTags, Tile, Chipolo,
  Pebblebee, Google Find My Device tags and any tag using the Apple/Google tracker standard, and
  whether a tag reports being separated from its owner. A separated tag raises an alert the first
  time it appears.
- **Find** — a warmer/colder signal meter for walking up to one device. Passive. On Android it also
  gives a rough closeness band, and with Wi-Fi listening it stays on the device's channel.
- **Known devices** — mark your own devices once so they are hidden everywhere, leaving only the
  unknowns.
- **Active tools (off by default)** — *Ring* a tag that is away from its owner, *Read info* from a
  tag, *Probe* a Bluetooth device for its maker, model and services. See
  [Passive and active](#passive-and-active).
- **Ignores itself** — the device's own radio addresses are read at start-up and never listed.

---

## How it works

1. **Listen.** Collect what nearby devices broadcast: Bluetooth advertisements, Wi-Fi probe requests
   and access-point beacons. Nothing is sent.
2. **Decode identity signals.** A MAC address alone is a poor identity because phones rotate it. So
   each device is described by signals that outlast a rotation:
   - Bluetooth: maker (company ID), advertised name, device type decoded from manufacturer and
     service data (Apple Continuity, Samsung, Google Fast Pair, Xiaomi and others), tracker-tag
     type, and whether the address is fixed or random.
   - Wi-Fi: the list of networks a device asks for, a fingerprint built from the contents of its
     probe requests, and its 802.11 frame counter.
3. **Snapshot.** The decoded records are written to a snapshot file. Both versions use the same
   record format.
4. **Compare.** Records from all snapshots are grouped into identities. Two records are the same
   identity when they share a strong signal: the same fixed address, the same maker plus name, the
   same *uncommon* asked-for network, or the same *uncommon* fingerprint. A signal shared by many
   devices (a public hotspot name, a popular phone model's fingerprint) is ignored, because it would
   merge strangers. Identities seen in at least two snapshots are reported.

Design rule: when the evidence is weak, devices stay separate. A fully randomized, silent phone is
correctly left as a one-off; it is never forced into a match.

---

## The two versions compared

| | Pineapple | Android | Android, rooted + Wi-Fi listening (own chip or USB-C adapter) |
|---|---|---|---|
| Bluetooth devices and tracker tags | Yes | Yes | Yes |
| Wi-Fi access points | Yes | Yes | Yes |
| Other devices' Wi-Fi (phones, laptops) | Yes | No | Yes |
| Asked-for networks and 802.11 fingerprint | Yes | No | Yes |
| Linking a rotating Wi-Fi address in Compare | Yes | No | Yes |
| Pairing one device's Wi-Fi and Bluetooth radios | Yes (low confidence) | No | No |
| Ring / Read info / Probe (Active mode) | Yes | Yes | Yes |
| Wi-Fi distance readout (RTT, Active mode) | No | Access points only; phone must support Wi-Fi RTT | Same; works alongside a USB adapter, not while the phone's own chip is listening |

What has and has not been tested on real hardware is stated in each folder
([Pineapple changelog](pineapple/CHANGELOG.md), [Android porting notes](android/docs/PORTING.md))
and in [`releases/RELEASE_NOTES.md`](releases/RELEASE_NOTES.md).

---

## Passive and active

**Passive by default.** Out of the box both versions only listen. They do not connect to or
transmit at any nearby device.

**Active mode is one switch, off by default.** Switching it on unlocks tools that contact a single
device you choose: Ring, Read info, Probe, and on Android the Wi-Fi distance readout. An active
tool can be noticed by an observer and may alert the device. On the Pineapple the switch is
`activeFp`; on Android it is *Active mode* under More, which shows one warning and switches off
again at every launch.

---

## Research implemented

Every identity signal comes from published research. The last two columns say which version uses
it.

| # | Technique | Paper | Venue | How SlipperyPickle uses it | Pineapple | Android |
|--:|---|---|---|---|---|---|
| 1 | Probed-SSID (PNL) linking | Martin et al., *A Study of MAC Address Randomization in Mobile Devices and When It Fails* | PoPETs 2017 · [arXiv:1703.02874](https://arxiv.org/abs/1703.02874) | Passive decode and Compare — devices probing the same *uncommon* SSID set are linked across rotated MACs | Yes | Rooted + adapter |
| 2 | 802.11 Information-Element fingerprint | Vanhoef et al., *Why MAC Address Randomization is not Enough* | ACM AsiaCCS 2016 | Passive 802.11 capture — per-device fingerprint from probe-request IEs, stable across MAC rotation | Yes | Rooted + adapter |
| 3 | 802.11 sequence number | Vanhoef et al. (as above) | ACM AsiaCCS 2016 | Passive 802.11 capture — captured and shown in device detail for manual rotation confirmation (not auto-merged) | Yes | Rooted + adapter (shown per device) |
| 4 | IE-fingerprint rarity rule | Probe-request fingerprinting studies | arXiv:2412.10548, 2408.01578, 2507.02478 (2024–25) | Compare — a fingerprint links identities only when rare, since same-model phones share IEs | Yes | Rooted + adapter |
| 5 | BLE randomized-address flag / stable-MAC identity | Becker et al., *Tracking Anonymized Bluetooth Devices* | PoPETs 2019 | Passive decode — public/static Bluetooth addresses are treated as stable identities | Yes | Yes |
| 6 | Apple Continuity decoding | Martin et al., *Handoff All Your Privacy – A Review of Apple's BLE Continuity Protocol* | PoPETs 2019 | Passive decode — Find My / Nearby / AirPods / Handoff / AirDrop / iBeacon → device type + OS family | Yes | Yes |
| 7 | Extended Continuity artifacts *(partial)* | Celosia & Cunche, *Discontinued Privacy: Personal Data Leaks in Apple BLE Continuity Protocols* | PoPETs 2020 | Passive decode — informs the Continuity type decoding | Yes | Yes |
| 8 | Advertised service-UUID identification | Zuo, Wen, Lin & Zhang, *Automatic Fingerprinting of Vulnerable BLE IoT Devices with Static UUIDs from Mobile Apps* | ACM CCS 2019 · DOI 10.1145/3319535.3354240 | Passive decode — service UUIDs identify device types without connecting (e.g. Xiaomi MIoT `0xFE95`) | Yes | Yes |
| 9 | Vendor / OS identification | Bluetooth SIG Assigned Numbers; IEEE OUI registry; Huawei CloudCampus & HarmonyOS docs | — | Passive decode — company IDs / OUIs label devices and gate correlation (never a match key) | Yes | Yes |
| 10 | Tracker-tag detection | Heinrich, Bittner & Hollick, *AirGuard – Protecting Android Users From Stalking Attacks By Apple Find My Devices* | [arXiv:2202.11813](https://arxiv.org/abs/2202.11813) (2022) · [code](https://github.com/seemoo-lab/AirGuard) | Passive decode, radar `T` flag and Compare — AirTag / Find My / SmartTag / Tile / Chipolo / Pebblebee / Google FMDN byte rules, incl. "separated from owner" | Yes | Yes |
| 11 | Standard tracker advertisement (DULT) | Ledvina, Lazarov, Detwiler & Polatkan (Apple & Google), *Detecting Unwanted Location Trackers Accessory Protocol* | IETF DULT working-group draft · [draft-ietf-dult-accessory-protocol-01](https://datatracker.ietf.org/doc/html/draft-ietf-dult-accessory-protocol-01) (Oct 2026; supersedes draft-ledvina-…-03) | Passive decode — tags advertising service data `0xFCB2` are labelled `DULT-tag`, with "separated" read from the near-owner bit | Yes | Yes |
| 12 | Persistence-based tag detection | Briggs & Geeng, *BLE-Doubt: Smartphone-Based Detection of Malicious Bluetooth Trackers* | IEEE SafeThings 2022 | Compare — flags tags / devices that persist across separated snapshots | Yes | Yes |
| 13 | Cross-radio Wi-Fi ↔ Bluetooth co-presence | Longo, Redondi & Cesana, *Pairing Wi-Fi and Bluetooth MAC Addresses Through Passive Packet Capture* | Med-Hoc-Net 2018 | Compare — low-confidence pairing of one device's two radios by RSSI co-presence | Yes | No |
| 14 | GATT service-UUID fingerprint | Celosia & Cunche, *Fingerprinting BLE Devices Based on the Generic Attribute Profile* | ACM IoT S&P 2019 · DOI 10.1145/3338507.3358617 | Active mode — **Probe** on a Bluetooth device's detail view | Yes | Yes (Active mode) |
| 15 | Non-owner "play sound" (ring a tag) | AirGuard (as #10); Roth, Freyer, Hollick & Classen, *AirTag of the Clones: Shenanigans with Liberated Item Finders*; DULT draft (as #11) | WOOT 2022 | Active mode — **Ring** on a tag's detail view, for tags separated from their owner | Yes | Yes (Active mode) |
| 16 | Wi-Fi distance readout (RTT) | Ibrahim et al., *Verification: Accuracy Evaluation of WiFi Fine Time Measurements on an Open Platform*; Schepers & Ranganathan, *Privacy-Preserving Positioning in Wi-Fi FTM* | MobiCom 2018; PoPETs 2022 | Active mode — **Measure distance** to an access point that answers 802.11mc / 802.11az timing requests | No | Yes (Active mode, phone needs Wi-Fi RTT) |

**Further reading** in [docs/PAPERS.md](docs/PAPERS.md): techniques that are only partly used or
deliberately constrained, techniques that are out of reach on this hardware and why, Find My /
Offline Finding research, related background, and the assessment of the Wi-Fi distance-measurement
papers.

---

## Limits that apply to both versions

- **Fully randomized, silent phones cannot be followed across address changes passively.** They
  stay as separate one-off devices.
- **A tracker tag near its owner changes address about every 15 minutes**, so Compare counts
  recurring tag *addresses* and also says how many tags were in view at once.
- **Signal strength is not distance.** The Find meter says warmer or colder, not metres.
- **Wi-Fi and Bluetooth only.** No cellular, Zigbee, LoRa or sub-GHz.

---

## Repository layout

| Path | Contents |
|---|---|
| `README.md`, `docs/PAPERS.md` | The tool as a whole: what it does, how it works, the research behind it |
| `pineapple/` | The payload, its tests and tools, and Pineapple-specific docs (install, usage, architecture, settings) |
| `android/` | App source, tests, build script, and Android-specific docs (install, use, rooted mode, porting notes) |
| `releases/` | The APK, the payload script, `SHA256SUMS.txt` and `RELEASE_NOTES.md` |

## License

[MIT](LICENSE).
