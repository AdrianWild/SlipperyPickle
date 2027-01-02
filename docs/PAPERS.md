# Research & References

SlipperyPickle is built on published academic work on wireless device tracking and
anti–MAC-randomization techniques. This page maps every technique to its source paper and states
honestly which ones are **implemented**, which are **partially** used, and which are **not feasible**
on the WiFi Pineapple (and why).

This page covers both versions (the WiFi Pineapple payload and the Android app). The feasibility
notes were written for the Pineapple; a phone has the same kind of commodity radios, so they apply
there too. The papers assessed for the Android Wi-Fi distance readout are in the last section.

The guiding principle: the WiFi Pineapple has commodity Wi-Fi/Bluetooth radios and busybox tooling — no
software-defined radio (SDR), no raw-IQ access, no specialized sniffers. Techniques that need that
hardware are documented here for completeness but are out of reach on this platform.

---

## Status at a glance (Android 0.12.2, 1 January 2027)

This section is the current summary. The sections further down were written at different times and
record what was known then; where they disagree with this table, this table is right. Everything
here is in the Android app only. The Pineapple payload (`v20261230`) has none of the additions below;
what it implements is the numbered table under *Implemented*.

**Implemented from the papers in the `Papers` folder**

| What the app does | Source | Since |
|---|---|---|
| Probe-request type signature, maker and Wi-Fi capability | Gentry & Pennarun; Vanhoef et al. 2016 | 0.8.0 |
| Joins a Bluetooth device's successive private addresses by hand-over timing | Jouans et al. 2021 | 0.9.0 |
| Find My advert from anything but a static random address is shown as "not a tag" | Chen et al. 2025 | 0.9.0 |
| Probe reads appearance, serial, hardware, software, system ID, product ID; layout fingerprint; "what a fingerprint tells" | Celosia & Cunche 2019 (GATT) | 0.9.0 |
| Bluetooth address described as static, resolvable or non-resolvable | Celosia & Cunche 2019 (*Saving Private Addresses*) | 0.9.0 |
| Signature table (seven iPhone and Galaxy generations, two tag patterns) and address-pattern hints | Fenske et al. 2021 | 0.10.0 |
| "Network access" line: has the password, sends unencrypted data, or asked to join | Ellis et al. 2025; Jangid et al. 2026 | 0.10.0 |
| Compare joins two private Wi-Fi addresses with the same fingerprint and mostly the same asked-for networks | Bravenec et al. 2022 | 0.10.0 |
| Apple device kind (iPhone/iPad/Watch or Mac) and state, marked as a 2019 rule | Martin et al. 2019 | 0.10.0 |
| Microsoft beacon: device kind, and the same machine joined across address changes | Celosia & Cunche 2019 | 0.10.0 |
| Second, stable Wi-Fi fingerprint stored beside the first | Robyns et al. 2017 (passive half) | 0.10.0 |
| Fast Pair accessory: "in pairing mode" with model ID, or "not in pairing mode" | Duttagupta et al. 2026 (*WhisperPair*) | 0.12.1 |
| Distance results never called secure | Antonijević et al. 2026 | already the case |

Not from a paper: Locate (0.12.0) uses the standard log-distance signal model; plain service names
(0.11.0) use the Bluetooth SIG assigned numbers.

**Assessed, not implemented**

| Item | Source | Why |
|---|---|---|
| Payload identifiers (name suffix, address inside a UUID) as the device key | Celosia & Cunche 2019 | Not built yet. |
| Extra Wi-Fi hints: sequence numbers above 2047, WPS present | Fenske et al. 2021 | Not built yet. |
| WPS UUID as a merge key | Bravenec et al. 2022 | Not built yet. |
| Linking Bluetooth LE to Classic through the radio chip | Ludant et al. 2021 | Needs a software-defined radio. |
| Clock-skew and driver-timing fingerprints | Franklin et al.; Pferscher; Neumann | Need timing the phone cannot measure. |
| Device audit checklist | Nadir et al. | Needs the device in hand or active network tests. |
| Burst statistics | Artunian 2023 | Gives no rule to add; supports what is already done. |

**Not assessed or not read**

| Paper | State |
|---|---|
| Abedi & Vasisht 2022, *Non-Cooperative Wi-Fi Localization* ("Wi-Peep") | PDF supplied; the automated reading was stopped by the assistant's safety filter twice. |
| Robyns et al. 2017, second (transmitting) half | Not read; the Wi-Fi adapter is receive-only. |
| *Analyzing Wi-Fi Probe Requests: Insights into MAC Randomization and Broadcasting Dynamics*, WCNC 2025 | Not obtained. |

---

## Implemented

| # | Signal / technique | Paper | Venue / year | How SlipperyPickle uses it |
|--:|--------------------|-------|--------------|----------------------------|
| 1 | **PNL (probed-SSID) linking** | Martin et al., *A Study of MAC Address Randomization in Mobile Devices and When It Fails* | PoPETs 2017 · arXiv:1703.02874 | Stage 1. Devices probing the same *uncommon* SSID set are linked into one identity even across rotated MACs. SSIDs seen for too many devices are treated as "public" and ignored. |
| 2 | **802.11 IE fingerprint** | Vanhoef et al., *Why MAC Address Randomization is not Enough* | ACM AsiaCCS 2016 | Stage 2. Per-MAC fingerprint from the ordered Information-Element tag list + HT/VHT/HE/extended-capability/rates/vendor bytes of probe requests. Stable across MAC rotation. |
| 3 | **802.11 sequence number** | Vanhoef et al. (as above) | ACM AsiaCCS 2016 | Stage 2. The sequence counter keeps incrementing across a MAC change. Captured and shown in the device-detail view for **manual** rotation confirmation (see *Partially implemented* for why it is not auto-merged). |
| 4 | **BLE randomized-address flag / stable-MAC identity** | Becker et al., *Tracking Anonymized Bluetooth Devices* | PoPETs 2019 | Stage 1. Uses the Bluetooth daemon's `le_random` flag: address type `0` (public/static) is treated as a stable, trackable identity; `1` (rotating) is not. |
| 5 | **Apple Continuity decoding** | Martin et al., *Handoff All Your Privacy – A Review of Apple's BLE Continuity Protocol* | PoPETs 2019 (popets-2019-0057) | Stage 1. Decodes Apple Continuity manufacturer-data message types (Find My, Nearby, AirPods, Handoff, AirDrop, iBeacon…) into a device type + OS family label. |
| 6 | **Extended Continuity artifacts** | Celosia & Cunche, *Discontinued Privacy: Personal Data Leaks in Apple BLE Continuity Protocols* | PoPETs 2020 (popets-2020-0003) | Stage 1 (partial). Informs the Continuity type decoding. Counters/battery artifacts are documented as a future enrichment (see below). |
| 7 | **GATT service-UUID fingerprint** | Celosia & Cunche, *Fingerprinting BLE Devices Based on the Generic Attribute Profile* | ACM IoT S&P 2019 · DOI 10.1145/3338507.3358617 | Stage 3 (active, opt-in). Enumerates a device's primary GATT service UUIDs — a profile fingerprint that is stable across address rotation. |
| 8 | **Cross-radio Wi-Fi↔BT co-presence** | Longo, Redondi & Cesana, *Pairing Wi-Fi and Bluetooth MAC Addresses Through Passive Packet Capture* | Med-Hoc-Net 2018 · HAL hal-01832528 | Compare step. Mutual-nearest-neighbour RSSI co-presence across snapshots produces low-confidence candidate pairings of one device's two radios. |
| 9 | **Vendor / OS identification** | Bluetooth SIG Assigned Numbers; Huawei CloudCampus & HarmonyOS documentation | — | Stage 1. BLE company IDs and Wi-Fi OUIs label devices (Apple / Samsung / Google / Huawei / Xiaomi / OnePlus / Oppo / vivo / Realme / Nubia (RedMagic) / ZTE / Honor / Meizu / Lenovo-Motorola / Transsion / HMD-Nokia / Nothing / LG / HTC / TCL / Alcatel / Fairphone / Asus / BlackBerry / …). Used only to **label and gate** correlation, never as a match key (e.g. all Apple devices share one company ID). |
| 10 | **Advertisement service-UUID identification** | Zuo, Wen, Lin & Zhang, *Automatic Fingerprinting of Vulnerable BLE IoT Devices with Static UUIDs from Mobile Apps* | ACM CCS 2019 · DOI 10.1145/3319535.3354240 | Stage 1. Advertised service UUIDs identify a device type without a connection. Basis for the **Xiaomi/Mi (Mijia/MIoT)** decode: BLE company ID `0x038F` and MIoT service UUID `0xFE95`, read passively from the Bluetooth daemon's `mfr`/`svcd` fields (same path as Apple/Samsung/Huawei/FastPair). |
| 11 | **Tracker-tag detection** | Heinrich, Bittner & Hollick, *AirGuard – Protecting Android Users From Stalking Attacks By Apple Find My Devices* | arXiv:2202.11813 (2022) · [code](https://github.com/seemoo-lab/AirGuard) | Stage 1 + Compare. AirGuard's byte rules classify AirTag and third-party Find My accessories (Apple `0x004C`, type `0x12`, status bits `0x30`; payload length `0x19` = **separated from owner**), Samsung SmartTag (service data `0xFD5A`, first byte `& 0xF8 == 0x10`), Tile (`0xFEED`, `02 00`), Chipolo (`0xFE33`), Pebblebee (`0xFA25`) and Google Find My Device network tags (`0xFEAA`, frame `0x40`; `0x41` = separated). Compare lists tags seen in ≥ `matchThreshold` snapshots, separated ones first — AirGuard's "same tag at several places" heuristic applied to snapshots. |
| 12 | **Standard tracker advertisement** | Ledvina, Lazarov, Detwiler & Polatkan (Apple & Google), *Detecting Unwanted Location Trackers Accessory Protocol* | IETF DULT working-group draft · [draft-ietf-dult-accessory-protocol-01](https://datatracker.ietf.org/doc/html/draft-ietf-dult-accessory-protocol-01) (Oct 2026; supersedes draft-ledvina-…-03) | Stage 1. Any tag implementing the cross-vendor spec advertises service data `0xFCB2`; such devices are labelled `DULT-tag`; the near-owner bit (second data byte, lowest bit: 1 = near owner, 0 = separated) marks it `[separated]`. |
| 13 | **Persistence-based tag detection** | Briggs & Geeng, *BLE-Doubt: Smartphone-Based Detection of Malicious Bluetooth Trackers* | IEEE SafeThings 2022 | Compare (concept). Flags any BLE device that persists with the user across time and place; this is what the recurring-identity and tracker sections do across snapshots. |
| 14 | **Non-owner "play sound" (ring a tag)** | AirGuard (as row 11); Roth, Freyer, Hollick & Classen, *AirTag of the Clones* (WOOT 2022); Apple/Google DULT draft (as row 12) | WOOT 2022 (AirTag of the Clones) | Stage 3 (active, opt-in). For a tracker **separated from its owner**, connects and writes the non-owner sound-trigger so a planted tag can be located. AirTag: service `7DFC9000-7D1C-4951-86AA-8D9728F8D66C`, characteristic `7DFC9001-…`, write byte `0xAF` (no handshake). This is the DULT-standard non-owner sound action AirGuard performs; the AirTag firmware specifics are analysed in *AirTag of the Clones*. DULT, third-party Find My and Pebblebee tags are attempted experimentally via an indication handshake; Tile, Chipolo and SmartTag expose no non-owner sound service. Opened from a tag's device-detail view. |

---

## Partially implemented / deliberately constrained

| Technique | Paper | Status & reason |
|-----------|-------|-----------------|
| **802.11 sequence-number *linking*** | Vanhoef et al., AsiaCCS 2016 | Sequence numbers are **captured and displayed**, but **not** fed into the automatic union-find. The WiFi Pineapple's monitor interface is single-channel, so frames transmitted on other channels leave gaps in the counter; auto-linking on a gapped counter would produce false merges. Left as an operator-confirmable signal. A safe automated use (a *sequence-consistency veto* that only *splits* over-merged devices, never merges) is a documented future option. |
| **BLE Continuity counters / battery** | Celosia & Cunche, PoPETs 2020 | Partly decoded for display only: the AirPods-family proximity-pairing message gives the model (AirPods 2 / 3 / Pro / Pro 2 / Max) and approximate bud / case battery in the device-detail view. Not verified against live AirPods, and deliberately not used as a linking artifact. |
| **IE fingerprint as a merge key** | Baccichet et al., arXiv:2412.10548 / 2408.01578 (2024); *StateFi*, arXiv:2507.02478 | Implemented as a **rarity rule**: these papers show identical IEs across same-model phones, so a fingerprint links identities only when shared by 2..`fpCommon` of them. Their ML / multi-channel methods are not implemented. |
| **Tracker separated-state for SmartTag / Chipolo** | AirGuard source | Separated-from-owner is decoded for Apple Find My and Google FMDN only. AirGuard reads SmartTag and Chipolo state from bit fields whose order its own code comments flag as reversed; not implemented until verified on a real tag. |
| **BLE address carryover (fine timing)** | Becker et al., PoPETs 2019 | Not used. The Bluetooth daemon aggregates per `(scan, mac)` with no per-advertisement timestamps, and the high-volume payloads (e.g. Find My) are shared class broadcasts rather than per-device — so the fine-timing carryover attack has nothing to key on here. |

---

## Not feasible on this hardware (documented for completeness)

| Technique | Paper | Why it can't run on the WiFi Pineapple |
|-----------|-------|-------------------------------|
| **BLE physical-layer RF (CFO) fingerprint** | Givehchian et al., *Evaluating Physical-Layer BLE Location Tracking Attacks on Mobile Devices* | IEEE S&P 2022 — requires a software-defined radio and raw-IQ capture plus signal-processing expertise. The WiFi Pineapple's BLE radio does not expose the physical-layer samples this needs. |
| **802.11 scrambler-seed fingerprint** | Vanhoef et al., AsiaCCS 2016 | A physical-layer artifact not exposed in the radiotap headers available from the WiFi Pineapple's monitor interface. |
| **AWDL / AirDrop identity leaks** | Stute et al., *A Billion Open Interfaces for Eve and Mallory* | USENIX Security 2019 — requires an AWDL channel-hopping sniffer and protocol stack that the WiFi Pineapple does not provide. |
| **Inter-frame-arrival timing attack** | Matte et al., *Defeating MAC Address Randomization Through Timing Attacks* | ACM WiSec 2016 — single-channel capture undermines the timing signature, and later work shows modern devices are largely immune. Low return for a meaningful false-positive risk, so intentionally not implemented. |
| **Radio-hardware (RF) fingerprint re-identification** | Mazokha, Bao, Sklivanitis & Hallstrom, *MobRFFI: Non-cooperative Device Re-identification for Mobility Intelligence* | arXiv:2503.02156 (2025) — needs raw IQ samples at 25 Msps from software-defined radios (several receivers); Wi-Fi only. The WiFi Pineapple exposes decoded frames and RSSI, not IQ. |
| **BLE allowlist side channel** | Zhang & Lin, allowlist-based side channel for BLE address tracking (ACM CCS 2022) | Active attack that spoofs a candidate central's address and watches whether the target answers. **Measured on this unit (Nov 2026):** `LE Set Random Address` (the HCI command needed to spoof the source address) returns `0x0C Command Disallowed` while blue5 is scanning. Running it would require stopping PineAP's BT scanning and seizing the controller — which removes the passive `blue5.db` feed the rest of the tool reads — and the differential response could not be validated without a bonded allowlisted target. Out of scope while the radio is shared with PineAP recon. |

---

## Related / active-fingerprinting background

These informed the design of Stage 3 and the active-mode roadmap but are not themselves implemented
as separate modules:

| Technique | Paper | Note |
|-----------|-------|------|
| **Active behavioral 802.11 fingerprinting** | Bratus, Cornelius, Kotz & Peebles, *Active Behavioral Fingerprinting of Wireless Devices* | ACM WiSec 2008 — fingerprint a device by how it responds to crafted/malformed frames. Possible via frame injection but intrusive and unreliable; a candidate future active module (would gate on `activeFp`). |
| **BTLEmap ("Nmap for BLE")** | Heinrich, Stute & Hollick | ACM WiSec 2020 (demo) — active BLE enumeration + GATT discovery; the reference design that Stage 3 mirrors. |
| **Advanced tag evasion** | *AirCatch: Effectively tracing advanced tag-based trackers* | arXiv:2602.07656 (2026) — tags that rotate or suppress adverts to evade AirGuard-style detection. Not implemented: needs per-advertisement timing the Bluetooth daemon does not keep. |
| **Tracker misuse without cooperation** | Despres, Davis, Dutta & Wagner, *DeTagTive: Linking MACs to Protect Against Malicious BLE Trackers* | ACM SNIP2+ 2023 · DOI 10.1145/3609396.3610544 — links a tag's rotating addresses passively. Not implemented: relies on fine-grained per-advert timing/RSSI that `blue5.db` aggregates away. |
| **AirTag, SmartTag and Tile protocols** | *A Tale of Three Location Trackers: AirTag, SmartTag, and Tile* (arXiv:2501.17452); *Security and Privacy Analysis of Tile's Location Tracking Protocol* (arXiv:2510.00350) | Protocol references behind the Tile `0xFEED` and SmartTag identifiers above. |
| **BLE spec traceability flaws** | Wu et al., *Finding Traceability Attacks in the Bluetooth Low Energy Specification and Its Implementations* | USENIX Security 2024 — IRK / BD_ADDR / CSRK / ID_ADDR reuse enable eight tracking attacks. Not implemented: the passive ones need pairing/bonding traffic that recon does not capture; the rest are active. |
| **Exclusive-use characteristics** | *IDBLEED* | NDSS 2025 — de-anonymizes BLE and Wi-Fi devices via exclusive-use characteristics. Reviewed from its summary only; not implemented. |
| **ML on probe IEs + timing + RSSI** | *Can Machine Learning Break Wi-Fi Privacy? A Study on MAC Address Randomization* | arXiv:2606.25788 (2026) — unsupervised clustering beats randomization. Not implemented (no ML on-device; single-channel timing); supports the IE rarity rule. |
| **Cross-protocol identifier linking** | Dutta, Dixit, Gni, Lueks & Singh, *CrossLink: Breaking Location Privacy by Linking Device Identifiers Across Protocols* | ACM CCS 2026 · arXiv:2609.09963 — a passive adversary bridges one protocol's identifier rotation with another protocol's still-stable identifier. Its results rest on LTE, ~200 sniffers per protocol, per-transmission timing and multi-site ranging; Wi-Fi alone reconstructs 0% of traces (per-probe randomization) and Wi-Fi + BLE at a single site is not evaluated - so it is **not reproduced here**. Used for two things: its measurement that phones rotate BLE addresses every 7-20 min (snapshot-spacing guidance in USAGE), and the `rotationLog` experiment, which measures how often a vanished randomized BLE address has exactly one possible successor at this site. On a first 3-minute run in a busy area only 82 of 312 did, so successor linking is **not** enabled. |
| **Tracker address-persistence heuristic** | DULT accessory-protocol draft (row 12), sec. 3.4.4 / 3.5.1 | A tag near its owner rotates its address every 15 min and only reports "separated" after 30+ min away; a separated tag holds one address for 24 h. `tagHoldMins` therefore flags a rotating-address tag (AirTag / Find My / DULT / Google FMDN) that keeps one address past 20 min as `[persistent]`. Our inference from the draft's timings, not a rule the draft states; Tile / Chipolo / SmartTag are excluded because we could not confirm their rotation. The companion *DULT Threat Model* (draft-ietf-dult-threat-model-05) lists the evasions this helps with (faked status byte) and those it does not (fast-rotating modified firmware). |
| **MAC randomization in current OSes** | Zúñiga, Bernardos & Andersdotter, *State of Affairs for Randomized and Changing MAC Addresses* | RFC 9724 (March 2025) — Android and iOS randomize the scanning MAC by default and keep one randomized MAC per joined network. That is why a learned raw MAC that is still being seen is kept alive in the known list rather than expired. |
| **Allowlist association attacks, formalised** | Jangid, Engelmann & Lin, *Association-based Privacy Attacks in Wireless Protocols: Formal Modeling and Mitigation* | arXiv:2608.11337 (2026; abstract only read) — models the BLE reconnection / Wi-Fi P2P allowlist attack family (see the allowlist row under *Not feasible*). Replay / relay based, i.e. active; context only. |
| **Samsung Offline Finding analysis** | Yu, Henderson, Tiu & Haines, *Privacy Analysis of Samsung's Crowd-Sourced Bluetooth Location Tracking System* | USENIX Security 2024 · arXiv:2210.14702 — Samsung's equivalent of Apple Find My; context for recognizing Samsung tracker beacons in Stage 1. |

## Find My / Offline Finding — protocol security & exploits (context)

The tracker-tag detection (row 11) and the opt-in **ring-a-tag** feature (row 14) decode Apple's Find
My / Offline Finding (OF) adverts and its non-owner sound protocol. The papers below reverse-engineered
and attacked that system. They define the threat model SlipperyPickle operates in — what a tag can do
and how advert-based detection is evaded — rather than adding a passive signal of their own. (Most are
offensive/physical-access or network-abuse work, so they are context, not implemented techniques.)

| Work | Paper | Relevance |
|------|-------|-----------|
| **OF protocol reverse-engineering + OpenHaystack** | Heinrich, Stute, Kornhuber & Hollick, *Who Can Find My Devices? Security and Privacy of Apple's Crowd-Sourced Bluetooth Location Tracking System* | PoPETs 2021(3):227–245 · popets-2021-0045 · arXiv:2103.02282 · [OpenHaystack](https://github.com/seemoo-lab/openhaystack) — the first full security/privacy analysis of Offline Finding: recovered the closed OF crypto/protocol, demonstrated a **location-correlation attack** and access to **~7 days of location history** (CVE-2020-9986), and released **OpenHaystack** (build-your-own Find My accessory). Foundational work behind AirGuard (row 11) and the byte-level Find My advert this tool decodes. |
| **AirTag firmware / hardware exploit** | Roth, Freyer, Hollick & Classen, *AirTag of the Clones: Shenanigans with Liberated Item Finders* | WOOT 2022 (IEEE S&P Workshops) — voltage-fault-injects the AirTag's **nRF52832** into debug mode to dump / reflash / clone firmware ("Air Glitcher"), and documents over-the-air AirTag control including **playing sound sequences** and firmware downgrade. Physical-access attack (not a passive signal), but the firmware-level analysis behind the non-owner "play sound" path used by **ring-a-tag** (row 14). |
| **Safety-alert evasion (cloned AirTag)** | *Track You: A Deep Dive into Safety Alerts for Apple AirTags* | PoPETs 2023(4):132–148 · popets-2023-0102 (Northeastern) — a stealthy **cloned AirTag that circumvents Apple's unwanted-tracking alerts**, plus alert-timing flaws (alerts can take 8+ hours by day). Advert-level detection can be defeated by a purpose-built tag. |
| **Anti-tracking evasion + defensive relay** | Hofhammer, Antonioli & Payer, *PRIVACYSHIELD: Relaying BLE Beacons to Counter Unsolicited Tracking* (EPFL / EURECOM / EPFL) | USENIX Security 2026 (**pre-print** — cite with that caveat) — shows attackers bypass the anti-stalking measures of offline-finding networks (Apple Find My, Google Find My Device, Samsung SmartThings Find), and proposes PRIVACYSHIELD, an ESP32-based relay that masks a victim's location by relaying the unauthenticated BLE beacons elsewhere. Reinforces why advert-based detection (ours included) has fundamental limits; pairs with the AirCatch entry above. |
| **Cross-brand anti-stalking evaluation** | Turk & Hutchings, *Stop Following Me! Evaluating the Effectiveness of Anti-Stalking Features of Personal Item Tracking Devices* | arXiv:2312.07157 (submitted 12 Dec 2023) — tested anti-stalking features across five tracker brands and found them insufficient to prevent many unwanted-tracking cases. |
| **Find My as a covert channel** | *Send My* (Positive Security — Bräunlein & Euler, 2021) + the *TagComm* covert-channel work | Abuses the Find My network as a low-rate **data-exfiltration channel** (even from air-gapped hosts via OpenHaystack firmware). Out of scope: not a signal a passive BLE listener can key on. Listed for completeness. |

## Probe-request fingerprinting (refinements to Stage 2)

Recent work extends the 802.11 probe-request fingerprint we use in Stage 2. We do not implement
these techniques (they need multi-channel capture and/or ML), but they bound what the IE signal can
do and their datasets explicitly include Chinese-OEM handsets (OnePlus, Oppo, Redmi, Xiaomi):

| Technique | Paper | Note |
|-----------|-------|------|
| **Compact IE fingerprints** | Pintor & Atzori, *Compact Probe Request Fingerprinting with Asymmetric Pairwise Boosting* | arXiv:2412.10548 (2024) — compresses probe-request IE fingerprints to <1% memory with comparable accuracy; dataset includes OnePlus/Oppo/Redmi/Xiaomi. |
| **Timing-based de-randomization** | *MAC Address De-Randomization using Multi-Channel Sniffers and Two-Stage Clustering* | arXiv:2408.01578 (2024) — the time-frequency pattern of probe-request emission links rotated MACs. Needs multi-channel sniffers (we are single-channel). |
| **State-transition identification** | *Effectively Identifying Wi-Fi Devices through State Transitions* | arXiv:2507.02478 (2025) — notes IE methods are weak when same-vendor devices share identical IEs and that firmware/OS updates shift fields; a caveat for our IE fingerprint. |
| **BLE re-identification** | *Learning to Link: Automatic Re-identification of BLE Devices Under MAC Address Randomisation* | arXiv:2609.26079 (2026) — ML re-id of BLE under randomization; cites a 2025 ACM TOPS allowlist side-channel attack. |

**Note on Chinese OEMs:** no brand-specific Wi-Fi/BT OS-fingerprinting paper exists — the literature
treats OnePlus / Oppo / vivo / Realme / Nubia (RedMagic) / Redmi etc. as generic Android. The
practical lever is therefore the vendor **identifiers** (row 9), not a new technique. Redmi has no
own Bluetooth SIG ID (it is Xiaomi, `0x038F`); RedMagic is Nubia (`0x08CA`).

## Defensive side (context)

| Work | Paper | Relevance |
|------|-------|-----------|
| **BLE PHY-fingerprint obfuscation** | Givehchian et al., *Practical Obfuscation of BLE Physical-Layer Fingerprints on Mobile Devices* | IEEE S&P 2024 — a firmware-only defense that rotates the physical-layer fingerprint with the MAC. If deployed on a device, it defeats the (SDR-only) PHY attack but does **not** affect the PNL / IE / GATT / sequence-number signals SlipperyPickle uses, which operate above the physical layer. |

---

*Citations are provided for identification. Consult the original papers for authoritative detail;
venue/ID strings are best-effort and should be verified against the publisher of record.*

---

## Wi-Fi distance measurement (Android): papers assessed

What was read before building the "Measure distance" tool (Wi-Fi RTT), and what each changed.

| Paper | Finding used | Effect on the Android app |
|---|---|---|
| Ibrahim et al., *Verification: Accuracy Evaluation of WiFi Fine Time Measurements on an Open Platform*, MobiCom 2018 | Metre-level accuracy in open line of sight; reflections are the main error; uncalibrated chipsets read short and can give negative distances up close | Several rounds and the median; spread shown; anything under 1 m shown as "under 1 m" |
| Singh et al., *Benchmarking and Security Considerations of Wi-Fi FTM*, arXiv 2303.03766 | 1-2 m in ideal conditions; error roughly halves each time channel width doubles; 20 MHz gives errors of several metres | Channel width shown, with a caution on 20 MHz |
| Survey of IEEE 802.11mc/az/bk FTM research, arXiv 2509.03901 | 802.11az improves on 1-2 m; one-sided ranging is less accurate | 802.11az used where phone and access point have it; no one-sided ranging |
| Schepers, Singh, Ranganathan, *Here, There, and Everywhere*, WiSec 2021 | 802.11mc distances can be made shorter or longer by a third party | Result worded as an estimate, not proof of position |
| Schepers, Ranganathan, *Privacy-Preserving Positioning in Wi-Fi FTM*, PoPETs 2022 | A phone that measures can be placed by a passive observer | Tool sits under Active mode, behind the detectability warning; one run per tap, never continuous |
| Antonijevic et al., *Secure Wi-Fi Ranging Today*, ARES 2026 (abstract only) | Secure ranging (802.11az) has little device support yet | No "secure" claim is made for any result |
| von Tschirschnitz, von Kirschten et al., *Timestamps Unchained*, WiSec 2026 (the 40C3 talk) | ESP32-C3 hardware timestamps ordinary frames at picosecond resolution; measured spread 0.08-0.27 m, distances about 2 m apart distinguishable, uncalibrated | Not portable: ESP32-C3 only, their firmware on both ends. Its filtering idea (median over many samples) matches what is used here |

Not read in full: the Antonijevic paper (abstract only) and parts of the survey.

---

## Scanning and fingerprinting: further papers assessed (31 December 2026)

A second pass for Wi-Fi and Bluetooth scanning, fingerprinting and locating work not covered above.
Each was read from its publisher or preprint page (linked). "Read" says how much: several could only
be read as an abstract, and three not at all. (Written 31 December 2026. Most have since been read in
full and several implemented: see *Status at a glance*.)

### Candidates worth building

| Paper | Read | What it shows | Needs | Fit for SlipperyPickle |
|---|---|---|---|---|
| Martinez, Rauf & Mohsen, *Bluetooth Low Energy in the Crosshairs: An Open Advertising-Layer Dataset and Lessons Learned from Spam Attack Analysis*, [arXiv:2612.15408](https://arxiv.org/abs/2612.15408) (Dec 2026) | Full page | A device flooding made-up Bluetooth adverts raised the number of distinct addresses from 11-18 to about 590 a minute, and was 68% of all traffic at its fastest setting. | Passive; an nRF52840 dongle in the paper. | **Good fit, small.** Count new Bluetooth addresses per minute and show a notice when it jumps. It also protects the tool: a flood fills the list and the snapshots with addresses that were never devices. Works on both versions. |
| Ren, Zhang, Liu & Li, *Snatcher: Apple Find My Network Exposes Your Lost Devices To Strangers*, ACM CCS 2026, [arXiv:2606.21067](https://arxiv.org/abs/2606.21067) | Full page | A stock Android phone walks its holder to a separated Find My device: signal strength fused with the phone's motion sensors reached about 90% success from 30 m; a second mode listens for the device's own sound with the microphone. | A phone only. The signal + motion mode is passive; the sound mode connects to the device. | **Good fit, medium.** The Find screen shows signal only. Adding the phone's motion sensors to say "turn left / keep going" is the paper's passive mode. The sound mode maps onto Ring (Active mode). Android only. |
| Gagnon, Gambs & Cunche, *RSSI-Based Fingerprinting of Bluetooth Low Energy Devices*, SECRYPT 2023, [DOI 10.5220/0012139600003555](https://scitepress.org/publishedPapers/2023/121396/pdf/index.html) | Full page | The pattern of signal strengths alone links a device's old and new address: about 99% when nothing moves, about 50% when devices move; better with more receivers. | Passive; ordinary Bluetooth scanner. | **Possible, Android only.** The phone sees every advert's signal strength (the Pineapple's Bluetooth service does not). Useful as a hint ("probably the same device as ...") at a fixed site, never as a merge: it fails when things move, and one receiver is the weakest case. |
| Robyns, Bonné, Quax & Lamotte, *Noncooperative 802.11 MAC Layer Fingerprinting and Tracking of Mobile Devices*, Security and Communication Networks 2017, [DOI 10.1155/2017/6235484](https://doi.org/10.1155/2017/6235484) | Abstract and summary | Builds the fingerprint from one probe request by weighting each bit by how stable and how distinguishing it is, measured on 28,048 devices. | Passive for this part. Its second part makes devices transmit on request, which is outside a listen-only tool. | **Possible refinement.** The present fingerprint hashes fixed fields; weighting bits would make it less brittle to fields that change between probes. Needs a set of captures to compute the weights, so it is a project of its own. |

### Context: changes what a detection means

| Paper | Read | What it shows | What it means here |
|---|---|---|---|
| Chen, Ma, Luo & Zeng, *Tracking You from a Thousand Miles Away! Turning a Bluetooth Device into an Apple AirTag Without Root Privileges*, [USENIX Security 2025](https://www.usenix.org/conference/usenixsecurity25/presentation/chen-junming) | Summary pages | A computer, phone or IoT device can be made to broadcast as a lost Find My item, because the network accepted any kind of Bluetooth address. | A row labelled "Find My tag" need not be a tag. Worth a line on the detail screen, and on the Pineapple (which knows the address type) a check for a Find My advert from an address of the wrong type. |
| Duttagupta, Antonijević, Preneel, Wyns & Singelée, *WhisperPair* (Google Fast Pair), IEEE S&P 2026, [whisperpair.eu](https://whisperpair.eu/) | Project page only at the time. Since read in full: *One Tap to Hijack Them All: A Security Analysis of the Google Fast Pair Protocol* (see the last section) | Many Fast Pair earbuds and speakers accept pairing when not in pairing mode; one never linked to an Android account can then be added to someone else's Find Hub. | A headset that starts showing up as a "Google Find My Device tag" is the visible sign. The tool already labels those adverts; nothing to add but this note. |
| Fenske, Brown, Martin, Mayberry, Ryan & Rye, *Three Years Later: A Study of MAC Address Randomization in Mobile Devices and When It Succeeds*, [PoPETs 2021(3)](https://petsymposium.org/popets/2021/popets-2021-0042.php) | Abstract and summary | 160 phone models tested: newer phones randomise well, many older ones still in use do not. Follow-up to row 1 of *Implemented*. | Supports marking made-up addresses "private addr" and not following them across sessions, while keeping the factory-address path for older devices. |
| Abedi & Vasisht, *Non-cooperative Wi-Fi Localization and its Privacy Implications* (Wi-Peep), MobiCom 2022 ([summary](https://uwaterloo.ca/news/media/waterloo-researchers-discover-security-loophole-allowing)) | Secondary sources only | Wi-Fi devices acknowledge frames from anyone; timing those replies places a device to about a metre in the paper's tests, 10-15 m where reply timing varies. | This is the known way to get metres to a Wi-Fi device that is not an access point (see the distance section). It requires transmitting to the device and precise timing hardware, so it is outside a listen-only tool and is **not proposed**. |

### Not enough read to assess

| Paper | Status |
|---|---|
| Bravenec, Torres-Sospedra, Gould & Fryza, *Exploration of User Privacy in 802.11 Probe Requests with MAC Address Randomization Using Temporal Pattern Analysis*, [arXiv:2206.10927](https://arxiv.org/abs/2206.10927) (2022) | Abstract only at the time (since read in full; rule implemented in 0.10.0): identifies devices by the timing pattern of their probe requests. No numbers or equipment in the abstract. Same family as the timing rows under *Not feasible* and *Probe-request fingerprinting*. |
| Jouans, Viana, Achir & Fladenmuller, *Associating the Randomized Bluetooth MAC Addresses of a Device*, IEEE CCNC 2021, [HAL hal-03045555](https://hal.archives-ouvertes.fr/hal-03045555) | Not read at the time; since read in full and implemented (0.9.0). |
| Ludant, Vo-Huu, Narain & Noubir, *Linking Bluetooth LE & Classic and Implications for Privacy-Preserving Bluetooth-Based Protocols*, IEEE S&P 2021 | Not read at the time (since read in full: needs a software-defined radio, not usable). Index summary: the chip design lets Bluetooth LE adverts be linked to Bluetooth Classic frames. Equipment unconfirmed. |
| Celosia & Cunche, *Saving Private Addresses: An Analysis of Privacy Issues in the Bluetooth-Low-Energy Advertising Mechanism*, 2019, DOI 10.1145/3360774.3360777 | Not read at the time; since read in full and implemented (0.9.0, 0.10.0). |

Every link above goes to the publisher, the authors, or a preprint server.

---

## OS and device-type identification: papers assessed (31 December 2026)

Assessed against what the tool captures today: probe requests (tag order plus the raw bytes of the
rate, HT, VHT, HE, extended-capability and vendor tags) and Bluetooth adverts. (Written 31 December
2026, before any of it was built: see *Status at a glance* for what has been implemented since.)

| Paper | Read | Finding | Verdict |
|---|---|---|---|
| Gentry & Pennarun, *Passive Taxonomy of Wifi Clients using MLME Frame Contents*, [arXiv:1608.01725](https://arxiv.org/abs/1608.01725) (2016, updated 2017); database at [NetworkDeviceTaxonomy/wifi_taxonomy](https://github.com/NetworkDeviceTaxonomy/wifi_taxonomy) (Apache-2.0) | Full paper and the database file | A text signature built from the tag order, vendor tags, and the HT / VHT / extended-capability / power values of a probe request and an association request identifies the device model; chipset, driver and board design each leave a mark. In Google's network, 382 signatures identified 59% of 441,388 devices. | **Method fits, database does not.** The probe half can be built from what is already captured. The database stopped in February 2018 (931 entries, nothing with Wi-Fi 6), so current phones would come back unknown. See notes below. |
| Martin et al., *Handoff All Your Privacy*, [PoPETs 2019](https://petsymposium.org/popets/2019/popets-2019-0057.pdf) (row 5 of *Implemented*), section 4.1.10 | Section read in full | The Apple "Nearby" advert gives the iOS major version: 1 data byte = iOS 10; 4 bytes starting `0x10` = iOS 11; 4 bytes starting `0x18` / `0x1C` = iOS 12. macOS is told from iOS by the advert flags. | **Rules are out of date.** They stop at iOS 12 (2019). The idea holds, but a current table would have to be measured on devices of known version. |
| Franklin et al., *Passive Data Link Layer 802.11 Wireless Device Driver Fingerprinting*, [USENIX Security 2006](https://www.usenix.org/legacy/events/sec06/tech/full_papers/franklin/franklin_html/index.html) | Sections 1-6 | Identifies the Wi-Fi driver from the time between probe requests (0.8 s bins); 77-96% on 17 drivers, from 30-minute traces on one channel. Cannot tell versions of one driver apart. | **Not suitable.** Needs a long stay on one channel (the tool changes channel), identifies a driver and not an OS, and the drivers are from 2006. |
| Neumann, Heen & Onno, *An Empirical Study of Passive 802.11 Device Fingerprinting*, [arXiv:1404.6457](https://arxiv.org/abs/1404.6457) (2012) | Most of the paper | Compares timing features of ordinary traffic; the best identify about 50-60% of devices, less in a busy setting; needs 50 or more frames per device in 5 minutes. | **Not suitable.** Tells individual devices apart, not their OS, and needs far more frames per device than probe requests supply. |
| *Analyzing Wi-Fi Probe Requests: Insights into MAC Randomization and Broadcasting Dynamics*, WCNC 2025 | Not read (page refused access) | - | Not assessed. |

Notes on the Gentry & Pennarun method, from the paper and from counting the database:

- **Probe request alone.** The full signature needs the association request, which the tool does not
  read and would seldom catch while changing channel. Counting the database: of 472 distinct probe
  halves, 378 (80%) belong to one model and 446 (94%) to one OS family, so the probe half alone is
  usually enough for the OS family. The family grouping in that count is ours and approximate.
- **Private addresses remove a qualifier.** 446 of the 931 entries are told apart only by the maker
  prefix of the address (140 for Samsung alone). A device probing from a made-up address has no
  maker prefix, so those Android entries cannot be separated.
- **Signatures move.** The paper reports different signatures per band, per noise level on Apple
  devices, and after OS updates; 14,333 distinct signatures were seen for far fewer models.
- **What is usable now.** The vendor tags inside the probe name the chipset maker and sometimes the
  device maker, independent of the address: for example tag `221(0017f2,...)` is Apple's own. That
  gives a maker or OS-family label to rows now shown as "Wi-Fi device · private addr".

---

## Device and OS identification in two modes: combined assessment (31 December 2026)

The same papers, sorted by the mode they would run in. Passive means listening only. Active means
the tool transmits or connects, and belongs under Active mode. This replaces the verdicts of the
section above where they differ.

### Passive mode

| Method | Paper | Verdict |
|---|---|---|
| Probe-request signature; maker and chipset from vendor tags | Gentry & Pennarun, arXiv:1608.01725 | **Build.** Data is already captured. Label from vendor tags first; keep the old database out until tested against a live capture. |
| Apple advert type gives device type and OS family | Martin et al., PoPETs 2019 | Implemented (row 5). |
| iOS major version from the "Nearby" advert | Martin et al., PoPETs 2019, sec. 4.1.10 | **Measure first.** Published rules end at iOS 12; needs a table from devices of known version. |
| Advertised service identifiers give device type | Zuo et al., CCS 2019 | Implemented (row 10). |
| Weighting probe-request bits by stability | Robyns et al., 2017 (summary only) | Later. Needs a capture set to compute weights. |
| Probe timing gives the driver | Franklin et al., USENIX Security 2006 | No. One channel for 30 minutes; drivers of 2006. |
| Traffic timing tells devices apart | Neumann et al., 2012 | No. Identifies individuals, not an OS; needs 50+ frames per device. |

### Active mode

| Method | Paper | Read | Verdict |
|---|---|---|---|
| Read the Device Information service over Bluetooth | Martin et al., PoPETs 2019, sec. 4.3 | Full section | **Build first.** Returned exact model strings ("iPhone9,1", "MacBookPro11,4") from every Apple product tested, with no prompt to the owner. One more read in the existing Probe tool. Result dates from 2019; check on a current device. |
| Keep the service list as a fingerprint | Celosia & Cunche, ACM IoT S&P 2019 (row 7); Heinrich et al., *BTLEmap*, WiSec 2020 | Summary; BTLEmap demo paper in full | **Build.** The Pineapple version has it. The Android Probe tool reads the list but does not store it. |
| Bluetooth Classic discovery, then service discovery | *A comprehensive Bluetooth security audit framework for IoT devices*, Computers & Security 2026 | Summary only | **Build in two steps.** Discovery adds Classic-only equipment with a name, class and fixed address. Whether the service list supports the paper's OS estimate is unconfirmed; phones are rarely discoverable. |
| Learn the Bluetooth stack's behaviour | Pferscher & Aichernig, arXiv:2211.16074 | Setup and results | **No.** Needs a Nordic nRF52840 dongle with modified firmware to send arbitrary link messages; tested on six development boards, no phones; one board crashed during learning. |
| Malformed Wi-Fi frames, watch the reply | Bratus et al., WiSec 2008 | Full paper | **No.** For client devices the tests work by breaking the device's connection or by answering as an access point. The authors call their client results work in progress, give no error rates, and report that several test devices needed a hard reboot. Also needs frame transmission from the external adapter, which is receive-only here. |
| Make a Wi-Fi device transmit on request | Robyns et al., 2017, second part | Summary only | **Not assessed.** Needs frame transmission. If that is ever enabled, this is the paper to read first: its output feeds the passive signature. |

How the modes combine: a label obtained once in Active mode (a model string, a service list) can
stay attached to the device, so later passive sightings of the same device carry it.

---

## Papers read in full from the `Papers` folder (assessed 31 December 2026)

Sixteen PDFs were supplied. Fourteen were read in full and are assessed below. Two were **not assessed**:
Robyns et al. 2017 (*Noncooperative 802.11 MAC Layer Fingerprinting*) and Abedi & Vasisht 2022
(*Non-Cooperative Wi-Fi Localization*, "Wi-Peep"); the automated reading of those two was stopped by the
assistant's safety filter. Everything below is an add-on. Implemented in Android 0.9.0: P1 (joining private Bluetooth addresses), P5 (Find My sender check), A1-A3 (fuller Probe, layout fingerprint, what a fingerprint tells). Implemented in 0.10.0: P2 (address patterns), P3, P4 (without the WPS UUID), P7, P8, P9. Not implemented: P6's payload identifiers and P2's extra hints. Both papers listed here as not assessed were retried on 1 January 2027: see *Status at a glance*.

### Passive mode: worth adding

| # | Addition | Source | Notes |
|---|---|---|---|
| P1 | Link one device's successive private Bluetooth addresses by hand-over timing: a new address first seen within 10 x the old one's advertising interval (seconds), nearest interval wins, maker and advert type must match, ignore addresses seen under 60 s | Jouans et al. 2021 | Needs only address and arrival time. No errors with 6 devices; under 5-10% mismatches in crowds. Biggest gap in the tool today: private addresses are not linked at all. |
| P2 | Wi-Fi address-scheme table: prefix `DA:A1:19` = Android 6-9, non-Google; first byte `02` with a Samsung signature = Samsung on Android 8/9; `92:68:C3` = Nexus 6; other private address = Apple or Android 9+; sequence numbers above 2047 and WPS present (= Android 7 or older) as extra hints | Fenske et al. 2021 | Uses fields already captured; unaffected by channel hopping. 264 phones, data ends 2020. |
| P3 | Seed the type-signature table with the paper's seven iPhone/Galaxy generation rows, plus tags (0,1,3) = Google and (0,1,50) = old Android | Fenske et al. 2021, Table 2 | Same signature format the tool already builds. Expect several signatures per device. |
| P4 | Merge private Wi-Fi addresses when the fingerprint is identical and more than half of the asked-for network names match (at least two), or the WPS UUID is identical | Bravenec et al. 2022 | Tightens the tool's existing rule. The paper has no ground truth. |
| P5 | Find My adverts: check the address type. A genuine item uses a static random address (top two bits `11`). A public address, or top bits `01`/`00`, means an ordinary computer or phone broadcasting as an item; label it so and do not skip status `0x00` | Chen et al. 2025 | Check is inferred from the paper, which gives no error rates. A device deliberately set to a static random address cannot be told apart. |
| P6 | Treat static random Bluetooth addresses like public ones (track across sessions); use identifiers embedded in the payload as the device key (name with hex suffix, 128-bit UUID containing an address, LE Bluetooth Device Address field) | Celosia & Cunche 2019 (*Saving Private Addresses*) | 53,500 addresses over 5 months. |
| P7 | Microsoft devices: same 23-byte salt + hash under different addresses = same machine (valid about 60 min); device type byte (Xbox, Windows desktop, phone) | Celosia & Cunche 2019 | |
| P8 | Apple refinements: Flags field separates iPhone/iPad/Watch from Mac from AirPods; type `0x0B` = Apple Watch; Nearby action code = live state (locked, active, on a call); Wi-Fi on/off byte | Martin et al. 2019 | iOS version rule covers iOS 10-12 only; label as legacy. Later work found the Handoff carry-over no longer works on iOS 13. |
| P9 | On the owner's own networks: a Wi-Fi client that completes joining is labelled "has the password"; one that tries and fails is labelled an outside attempt | Ellis et al. 2025; Jangid et al. 2026 | Extending the papers' Wi-Fi Direct finding to an ordinary home network is our inference. Needs join frames captured. |

### Active mode: worth adding

| # | Addition | Source | Notes |
|---|---|---|---|
| A1 | Probe: fingerprint the full layout (service, characteristic, properties, order) instead of the service list alone | Celosia & Cunche 2019 (*GATT*) | Service list alone carries 2.1 bits; layout 2.8; layout plus values 4.4. 13,295 devices. Allow 2-7 s per device. |
| A2 | Probe: also read Appearance, Serial Number, System ID, PnP ID, hardware and software revision | same | Readable without pairing on 95-99% of devices that have them. Serial/System ID/PnP ID identify one unit; Model Number is the best type label. |
| A3 | Rule: on a private-address device the Probe fingerprint is a type label only, never an identity; on a stable address it is close to unique (94.75%) | same | Most iPhones share one profile. |
| A4 | Distance results: show the method actually used, and never call a result secure. Almost all results today are unprotected 802.11mc | Antonijević et al. 2026 | No phone tested exposed 802.11az secure ranging. Paper has no accuracy figures. Matches the tool's current "estimate" wording. |

### Not usable in this tool

| Paper | Why |
|---|---|
| Ludant et al. 2021 (*Linking Bluetooth LE & Classic*) | Needs a software radio and 10-microsecond timing. |
| Pferscher & Aichernig 2023 | Needs a special radio sending non-standard packets; made one test board stop responding until reset. Covers six chips. |
| Neumann et al. 2014 | Needs microsecond timing on one fixed channel and all frame types. |
| Franklin et al. 2006 | Signature table is for 2006 drivers on one fixed channel with stable addresses. |
| Ellis et al. 2025, Jangid et al. 2026 (Bluetooth parts) | Need relaying or replaying of other devices' traffic, which the tool does not do. |

### Corrections to the tool's current logic

- The kept "service fingerprint" is the weakest fingerprint measured and must not be presented as identity (A1, A3).
- "Public vs private" is too coarse: static random addresses are permanent (P6).
- A Find My advert is not always a tag: iPhones and Macs send the same format, and ordinary computers can too (P5).
- The 20-minute "rarely changing address" flag should run on a linked chain of addresses once P1 exists.

### Implemented from the earlier sections

Android 0.8.0 implemented, from the sections above: the probe-request type signature (Gentry &
Pennarun), keeping what Probe reads, Bluetooth Classic search and Read services (Active mode), and
reloading a stored driver file. Statements above that "nothing here is implemented yet" predate that.

### Robyns et al. 2017, passive half (assessed 1 January 2027)

*Noncooperative 802.11 MAC Layer Fingerprinting and Tracking of Mobile Devices*, Security and
Communication Networks, 2017. Only the passive probe-request fingerprint was read; the paper's second
technique transmits frames and was not assessed. Abedi & Vasisht 2022 ("Wi-Peep") remains not
assessed: the automated reading was stopped by the assistant's safety filter twice.

- **Method:** for every bit of every tag, measure how much it differs between devices and how often it
  changes for one device; keep only bits that never change for a device; compare by exact equality.
  The order of tags counts as one more field.
- **Results:** a single frame gives a unique fingerprint for 68-80% of devices among 50-100 devices,
  33% among 1,000 and 15% among 10,000. 51,975 probe requests from a 2015 festival.
- **What changes for one device (their Table 1):** the asked-for network name; the channel field;
  close to half of the vendor-specific bytes; the tag order a little (an optional tag comes and goes).
  Rate, HT, VHT and extended-capability tags are almost perfectly stable.
- **For this tool:** the Wi-Fi fingerprint hashes vendor tags whole and the full tag order, so one
  device can show two or more fingerprints. Implemented in Android 0.10.0 as a second, stable
  fingerprint kept beside the first (rate, HT, VHT and extended-capability tags whole; vendor and
  extension tags by kind only; no tag order). The first fingerprint and the Pineapple rule are unchanged.

### Nadir et al., An Auditing Framework For Vulnerability Analysis of IoT System (assessed 1 January 2027)

A proposal for a checklist-driven audit of a device's hardware, firmware and communication, built from
existing open-source tools and following OWASP and ENISA guidance. Not a finished tool; tried by hand
on one unnamed IP camera. Year not given in the file (references run to March 2019).

- **Bluetooth content:** one check only: does a beacon advertise its UUID, Major and Minor in the
  clear. No GATT, pairing or characteristic checks.
- **Everything else** needs the device in hand, its firmware image, a network scan or login attempts,
  which this tool does not do.
- **For this tool:** nothing new to implement. At most a wording idea: list which radios a device
  exposes (Bluetooth LE, Classic, Wi-Fi) and note a beacon that broadcasts its identifiers in the clear.

### Implemented in Android 0.10.0

From the sixteen-paper assessment: the Fenske 2021 signature rows and address patterns, the
join-success label (Ellis 2025, Jangid 2026), the stricter Compare rule (Bravenec 2022), Apple device
kind and state (Martin 2019), the Microsoft beacon identity (Celosia & Cunche), and the Robyns 2017
stable fingerprint. Android only; the Pineapple payload is unchanged.


### Two more PDFs (assessed 1 January 2027)

**Duttagupta, Wyns, Antonijević, Singelée & Preneel, *One Tap to Hijack Them All: A Security Analysis
of the Google Fast Pair Protocol* ("WhisperPair"), IEEE S&P 2026.** Read for its findings and passive
indicators only.

- **Finding:** many Fast Pair accessories accept a new host when not in pairing mode. 17 of 25 tested
  models from 16 makers were affected (their Table 1). CVE-2025-36911; reported to Google 14 August 2025.
  The fix is a firmware update from the accessory's maker.
- **What a listener can see:** an advert carrying the 3-byte model ID means the accessory is in pairing
  mode; otherwise it sends changing account-key data. Nothing in an advert shows whether a unit is
  affected, updated, linked to an account, or in the Find Hub network.
- **For this tool:** a wording change only, implemented in Android 0.12.1: show "in pairing mode" when a
  model ID is present, "not in pairing mode" otherwise. The tool must not say a unit is affected or safe.

**Artunian, *Analysis of Wi-Fi Probe Request Bursts for Device Counting*, MS thesis, San Francisco
State University, May 2023.** This is not the WCNC 2025 paper, which is still unread.

- **What it is:** statistics on probe-request bursts from nine phones, each alone in a shielded room
  for 24 hours. Despite the title it builds no counter and reports no counting accuracy.
- **Findings:** most phones use a new address for every burst; burst duration, sequence range and
  burst length differ between phone models only when averaged over 30 to 60 minutes or more; one phone
  sends two different kinds of probe request, and two different models can send an identical one.
- **For this tool:** no new rule. It supports two things already done: a Wi-Fi row is closer to one
  burst than one device, and one device may hold more than one fingerprint. It gives no time threshold
  for joining rows.
