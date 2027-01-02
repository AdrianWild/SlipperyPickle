#!/bin/bash
# SlipperyPickle self-test. Needs only bash + awk + sort (runs on the Pineapple's busybox and on a
# desktop). It extracts the embedded awk programs and a few pure functions from payload.sh and
# checks them against fixed inputs - no radios, no databases, nothing is transmitted.
#   usage:  bash tests/run_tests.sh [path/to/payload.sh]
PAYLOAD="${1:-$(dirname "$0")/../payload.sh}"
[ -f "$PAYLOAD" ] || { echo "payload not found: $PAYLOAD"; exit 2; }
W=$(mktemp -d 2>/dev/null || echo "/tmp/sp_test.$$"); mkdir -p "$W"; trap 'rm -rf "$W"' EXIT
PASS=0; FAIL=0; TAB=$(printf '\t')
ok()  { if [ "$2" = "$3" ]; then PASS=$((PASS+1)); else FAIL=$((FAIL+1)); echo "FAIL: $1"; echo "   expected [$3]"; echo "   got      [$2]"; fi; }
has() { if printf '%s' "$2" | grep -q -- "$3"; then PASS=$((PASS+1)); else FAIL=$((FAIL+1)); echo "FAIL: $1 (no [$3] in [$2])"; fi; }
hasnt(){ if printf '%s' "$2" | grep -q -- "$3"; then FAIL=$((FAIL+1)); echo "FAIL: $1 (unexpected [$3])"; else PASS=$((PASS+1)); fi; }

heredoc() { OPEN_LINE="cat > \"\$$1\" <<'$2'" CLOSE_LINE="$2" awk '$0==ENVIRON["OPEN_LINE"]{f=1;next} f&&$0==ENVIRON["CLOSE_LINE"]{f=0} f' "$PAYLOAD" > "$W/$1.awk"; }
heredoc trackerAwk TRKEOF; heredoc collectorAwk AWKEOF; heredoc fpcapAwk FPEOF; heredoc snapAwk SNEOF; heredoc cmpAwk CMEOF
for a in trackerAwk collectorAwk snapAwk cmpAwk fpcapAwk; do ok "extracted $a" "$([ -s "$W/$a.awk" ] && echo yes)" "yes"; done
{ for f in makeBar liveLatest liveFrame checkTagAlerts pruneKnown markKnown doCompare detailLine showDeviceDetailLive learnKnown; do sed -n "/^$f() {/,/^}/p" "$PAYLOAD"; done
  grep -E '^(bandStats|liveSnapshotRows|countSnaps|radioFlag|spinStart|spinStop|isRandomMac)\(\)' "$PAYLOAD"; } > "$W/funcs.sh"
. "$W/funcs.sh"
# framework stubs
LOG(){ echo "LOG $*" >> "$W/ui.log"; }; LED(){ :; }; vibrate(){ echo "VIBRATE $1" >> "$W/ui.log"; }
PROMPT(){ :; }; ALERT(){ echo "ALERT $1" >> "$W/ui.log"; }; ERROR_DIALOG(){ echo "ERR $*" >> "$W/ui.log"; }
START_SPINNER(){ echo 1; }; STOP_SPINNER(){ :; }

SNAP(){ awk -f "$W/trackerAwk.awk" -f "$W/snapAwk.awk"; }
CMP(){ awk -F'|' -v TH=2 -v NS="${NS:-2}" -v TOL=10 -v XMIN=2 -v CMN=6 -v FCM=4 -v XCAP=8 -v KNOWN="${1:-/dev/null}" -v HIST="${2:-/dev/null}" -v NOW=2000000000 -f "$W/cmpAwk.awk"; }
# rec: snap src mac rnd ven fp probes bleco blen model host os rssi isap first last
rec(){ printf '%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s\n' "$1" "$2" "$3" "$4" "$5" "$6" "$7" "$8" "$9" "${10}" "${11}" "${12}" "${13}" "${14}" "${15}" "${16}"; }
count(){ printf '%s\n' "$1" | grep -c "^$2$TAB"; }

echo "== 1 collector =="
printf 'AA:BB:CC\tTestVendor Inc\n' > "$W/oui"
printf '%s\n' 'W|100|AA:BB:CC:11:22:33|-40|2412' 'B|100|11:22:33:44:55:66|-50|76|iPhone|||' 'B|100|77:88:99:AA:BB:CC|-55|1946||||' \
  'B|100|11:22:33:44:55:01|-50|76||4C00121910AA||' 'B|100|11:22:33:44:55:02|-55|76||4C0012020011||' \
  'B|100|11:22:33:44:55:03|-60|||0|0516B2FC0100|' 'B|100|11:22:33:44:55:04|-60||||0516B2FC0101|' 'FLUSH|100' \
  | awk -v OUIFILE="$W/oui" -v OBS="$W/cobs" -f "$W/trackerAwk.awk" -f "$W/collectorAwk.awk"
out=$(cat "$W/cobs")
has "wifi vendor from OUI (first word)" "$out" 'AA:BB:CC:11:22:33|-40|WIFI|TestVendor|||2412'
has "BLE company 76 -> Apple"           "$out" '|BLE|.*|Apple|iPhone'
has "BLE company 1946 -> Oppo"          "$out" '|BLE|.*|Oppo|'
f9(){ printf '%s\n' "$out" | awk -F'|' -v m="$1" '$2 ~ m {print $9}'; }
ok "AirTag separated tagged in field 9" "$(f9 '55:01$')" "AirTag [separated]"
ok "non-tag Find My not tagged"         "$(f9 '55:02$')" ""
ok "DULT separated (bit0=0)"            "$(f9 '55:03$')" "DULT-tag [separated]"
ok "DULT near owner (bit0=1)"           "$(f9 '55:04$')" "DULT-tag"

echo "== 1a collector: the Pager's own addresses are never listed =="
rm -f "$W/cobs3"
printf '%s\n' 'W|100|02:13:37:00:00:01|-9|2412' 'W|100|AA:BB:CC:11:22:33|-40|2412' 'B|100|00:13:37:00:00:02|-20|||||' 'B|100|11:22:33:44:55:66|-50|76|iPhone|||' 'FLUSH|100' \
  | awk -v OUIFILE="$W/oui" -v OBS="$W/cobs3" -v OWN="02:13:37:00:00:01,00:13:37:00:00:02," -f "$W/trackerAwk.awk" -f "$W/collectorAwk.awk"
ok "own Wi-Fi + Bluetooth addresses dropped, others kept" "$(cut -d'|' -f2 "$W/cobs3" | tr '\n' ' ')" "AA:BB:CC:11:22:33 11:22:33:44:55:66 "
ok "startup collects own addresses (interfaces + BT adapter)" "$(grep -c 'cat /sys/class/net/\*/address' "$PAYLOAD")$(grep -c 'BD Address' "$PAYLOAD")" "11"
ok "a manual snapshot restarts the auto-snapshot timer" "$(sed -n '/^snapshotAndClear() {/,/^}/p' "$PAYLOAD" | grep -c '\[ "\$mode" = auto \] || startAutoSnap')" "1"
ok "Compare never calls addresses 'tags' in its alerts" "$(grep -c 'ALERT "SlipperyPickle: \$tcount tracker tag' "$PAYLOAD")$(grep -c 'tag address(es) recurring (\$tagWords)' "$PAYLOAD")" "02"

echo "== 1b collector: persistent-address tags + rotation log =="
COL(){ awk -v OUIFILE="$W/oui" -v OBS="$W/cobs2" -v HOLD="$1" -v ROTLOG="$2" -f "$W/trackerAwk.awk" -f "$W/collectorAwk.awk"; }
rm -f "$W/cobs2"
printf '%s\n' 'B|1000|11:22:33:44:55:01|-50|76||4C0012021000|||1' 'B|1000|11:22:33:44:55:09|-50||||0716EDFE0200AABB||0' 'FLUSH|1000' \
  'B|1900|11:22:33:44:55:01|-50|76||4C0012021000|||1' 'FLUSH|1900' \
  'B|2300|11:22:33:44:55:01|-50|76||4C0012021000|||1' 'B|2300|11:22:33:44:55:09|-50||||0716EDFE0200AABB||0' 'FLUSH|2300' | COL 1200 ""
tagAt(){ awk -F'|' -v t="$1" -v m="$2" '$1==t && $2 ~ m {print $9}' "$W/cobs2"; }
ok "tag under the hold time is plain"        "$(tagAt 1900 '55:01$')" "AirTag"
ok "same address past the hold -> persistent" "$(tagAt 2300 '55:01$')" "AirTag [persistent]"
ok "fixed-address tag type (Tile) never persistent" "$(tagAt 2300 '55:09$')" "Tile"
rm -f "$W/cobs2"; printf '%s\n' 'B|1000|11:22:33:44:55:01|-50|76||4C0012021000|||1' 'FLUSH|1000' 'B|9000|11:22:33:44:55:01|-50|76||4C0012021000|||1' 'FLUSH|9000' | COL 0 ""
ok "tagHoldMins=0 turns it off"              "$(tagAt 9000 '55:01$')" "AirTag"
rm -f "$W/rot"
printf '%s\n' 'B|1000|AA:00:00:00:00:01|-60|76|||||1' 'B|1000|AA:00:00:00:00:02|-80|76|||||1' 'B|1000|AA:00:00:00:00:07|-61|76|||||0' 'FLUSH|1000' \
  'B|1010|AA:00:00:00:00:01|-60|76|||||1' 'B|1010|AA:00:00:00:00:02|-80|76|||||1' 'FLUSH|1010' \
  'B|1020|AA:00:00:00:00:03|-62|76|||||1' 'B|1020|AA:00:00:00:00:02|-80|76|||||1' 'B|1020|AA:00:00:00:00:04|-30|76|||||1' 'FLUSH|1020' \
  'B|1040|AA:00:00:00:00:03|-62|76|||||1' 'B|1040|AA:00:00:00:00:04|-30|76|||||1' 'FLUSH|1040' \
  'B|1070|AA:00:00:00:00:03|-62|76|||||1' 'B|1070|AA:00:00:00:00:04|-30|76|||||1' 'FLUSH|1070' | COL 0 "$W/rot"
ok "vanished address with one close-signal successor" "$(grep '|AA:00:00:00:00:01|' "$W/rot")" "1010|AA:00:00:00:00:01|-60|1|AA:00:00:00:00:03"
ok "vanished address with no similar-signal successor" "$(grep '|AA:00:00:00:00:02|' "$W/rot")" "1020|AA:00:00:00:00:02|-80|0|"
ok "public (non-random) addresses are not logged" "$(grep -c '00:07' "$W/rot")" "0"
ok "each vanished address logged once"       "$(wc -l < "$W/rot" | tr -d ' ')" "2"

echo "== 2 snapshot enrichment =="
D(){ printf 'D\t%s\t%s\t%s\t-50\t%s\t%s\t%s\t1\t2\n' "$1" "$2" "$3" "$4" "$5" "$6"; }   # key src mac ven bleco blen
r=$(printf 'D\t080027ABCDEF\tWIFI\t08:00:27:AB:CD:EF\t-40\tPCS\t\t\t1000\t1200\n' | SNAP)
ok "15 fields"           "$(printf '%s' "$r" | awk -F'|' '{print NF}')" "15"
ok "global wifi MAC rnd=0" "$(printf '%s' "$r" | cut -d'|' -f3)" "0"
ok "first|last kept"     "$(printf '%s' "$r" | cut -d'|' -f14,15)" "1000|1200"
ok "local-admin MAC rnd=1" "$(D K0 WIFI 0A:00:27:AB:CD:EF | SNAP | cut -d'|' -f3)" "1"
ok "BLE le_random=1"     "$( { printf 'B\tK1\t1\t\t\t\n'; D K1 BLE CC:00:FF:EE:11:22 "" Apple; } | SNAP | cut -d'|' -f3)" "1"
model(){ { printf 'B\tK\t1\t%s\t%s\t%s\n' "$1" "$2" "$3"; D K BLE AA:AA:AA:AA:AA:01; } | SNAP | cut -d'|' -f9; }
ok "AirTag separated"    "$(model 4C00121910AA)" "AirTag [separated]"
ok "AirTag near owner"   "$(model 4C0012021000)" "AirTag"
ok "Tile"                "$(model '' 0716EDFE0200AABB)" "Tile"
ok "SmartTag"            "$(model '' 17165AFD151869030635)" "SmartTag"
ok "Chipolo (svc16)"     "$(model '' '' FE33)" "Chipolo"
ok "DULT separated"      "$(model '' 0516B2FC0100)" "DULT-tag [separated]"
ok "DULT near owner"     "$(model '' 0516B2FC0101)" "DULT-tag"
ok "AirPods Pro model"   "$(model 4C000719010E2055AA)" "AirPods Pro"
ok "AirPods unknown model" "$(model 4C00071901FFFF55AA)" "AirPods"
ok "Xiaomi MIoT uuid"    "$(model '' '' FE95)" "Xiaomi/Mi"
ok "AP flag"             "$( { printf 'A\tK2\n'; D K2 WIFI 34:AA:BB:CC:DD:EE Net; } | SNAP | cut -d'|' -f13)" "1"
ok "OS family Apple"     "$(D K3 BLE AA:AA:AA:AA:AA:05 Apple Apple | SNAP | cut -d'|' -f11)" "iOS/macOS"
ok "OS family tag"       "$( { printf 'B\tK\t1\t4C00121910AA\t\t\n'; D K BLE AA:AA:AA:AA:AA:01; } | SNAP | cut -d'|' -f11)" "tag"
ok "BLE with unknown address type is treated as rotating" "$(D K9 BLE CC:00:FF:EE:11:99 "" Apple | SNAP | cut -d'|' -f3)" "1"
ok "PNL attached"        "$( { printf 'P\tK4\thomenet;cafe\n'; D K4 WIFI 0A:00:00:00:00:09; } | SNAP | cut -d'|' -f6)" "homenet;cafe"

echo "== 3 correlation =="
out=$( { rec 1 WIFI 0A:00:00:00:00:01 1 "" "" "" "" "" "" alice "" -50 0 1000 1100
         rec 2 WIFI 0A:00:00:00:00:02 1 "" "" "" "" "" "" alice "" -52 0 1200 1300; } | CMP)
ok "hostname links two random MACs" "$(count "$out" f)" "1"
ok "dwell = last-first"  "$(printf '%s\n' "$out" | awk -F'\t' '$1=="f"{print $7}')" "300"
out=$( { rec 1 WIFI 0A:00:00:00:00:11 1 "" "" "rarenet;x1" "" "" "" "" "" -50 0 1 2
         rec 2 WIFI 0A:00:00:00:00:12 1 "" "" "rarenet;x2" "" "" "" "" "" -50 0 1 2; } | CMP)
ok "rare probed SSID links rotated MACs" "$(count "$out" f)" "1"
out=$( { for i in 1 2 3 4 5 6 7 8; do rec 1 WIFI 0A:00:00:00:01:0$i 1 "" "" "FreeWifi" "" "" "" "" "" -50 0 1 2; done
         rec 2 WIFI 0A:00:00:00:02:01 1 "" "" "FreeWifi" "" "" "" "" "" -50 0 1 2; } | CMP)
ok "public SSID does not link" "$(count "$out" f)" "0"
out=$( { rec 1 WIFI 0A:00:00:00:00:21 1 "" "O:1,2#x" "" "" "" "" "" "" -50 0 1 2
         rec 2 WIFI 0A:00:00:00:00:22 1 "" "O:1,2#x" "" "" "" "" "" "" -50 0 1 2; } | CMP)
ok "rare IE fingerprint links" "$(count "$out" f)" "1"
out=$( rec 1 WIFI 00:11:22:33:44:55 0 Cisco "" "" "" "" "" "" "" -50 0 1 2 | CMP)
ok "seen once is not flagged" "$(count "$out" f)" "0"
out=$( { rec 1 WIFI 34:AA:BB:CC:DD:EE 0 Net "" "" "" "" "" "" "" -40 1 1 2; rec 2 WIFI 34:AA:BB:CC:DD:EE 0 Net "" "" "" "" "" "" "" -40 1 1 2
         rec 1 BLE C0:00:00:00:00:01 0 "" "" "" Apple Watch "" "" iOS/macOS -41 0 1 2; rec 2 BLE C0:00:00:00:00:01 0 "" "" "" Apple Watch "" "" iOS/macOS -41 0 1 2; } | CMP)
has "access point labelled AP" "$out" "AP Net"
ok  "AP never paired cross-radio" "$(printf '%s\n' "$out" | awk '$1=="CROSS"{print $2}')" "0"
out=$( { rec 1 WIFI 00:11:22:33:44:01 0 Acme "" "" "" "" "" "" Android -50 0 1 2; rec 2 WIFI 00:11:22:33:44:01 0 Acme "" "" "" "" "" "" Android -60 0 1 2
         rec 1 BLE C0:00:00:00:00:02 0 "" "" "" Samsung Buds "" "" Android -52 0 1 2; rec 2 BLE C0:00:00:00:00:02 0 "" "" "" Samsung Buds "" "" Android -61 0 1 2; } | CMP)
ok "co-present WiFi+BT pair found" "$(printf '%s\n' "$out" | awk '$1=="CROSS"{print $2}')" "1"
out=$( { rec 1 WIFI 00:11:22:33:44:01 0 Acme "" "" "" "" "" "" Android -50 0 1 2; rec 2 WIFI 00:11:22:33:44:01 0 Acme "" "" "" "" "" "" Android -60 0 1 2
         rec 1 BLE C0:00:00:00:00:02 0 "" "" "" Apple Watch "" "" iOS/macOS -52 0 1 2; rec 2 BLE C0:00:00:00:00:02 0 "" "" "" Apple Watch "" "" iOS/macOS -61 0 1 2; } | CMP)
ok "OS conflict blocks pairing" "$(printf '%s\n' "$out" | awk '$1=="CROSS"{print $2}')" "0"
out=$( { rec 1 BLE D0:00:00:00:00:01 1 "" "" "" "" "" "AirTag [separated]" "" tag -50 0 1 2; rec 2 BLE D0:00:00:00:00:01 1 "" "" "" "" "" "AirTag [separated]" "" tag -50 0 1 2
         rec 1 BLE D0:00:00:00:00:02 1 "" "" "" "" "" "Tile" "" tag -50 0 1 2; rec 2 BLE D0:00:00:00:00:02 1 "" "" "" "" "" "Tile" "" tag -50 0 1 2; } | CMP)
ok  "trackers counted, 1 separated" "$(printf '%s\n' "$out" | awk '$1=="TRACKERS"{print $2" "$3}')" "2 1"
ok  "separated tag listed first" "$(printf '%s\n' "$out" | awk -F'\t' '$1=="t"{print $3; exit}')" "AirTag [separated]"
echo 'H:bob' > "$W/known"
out=$( { rec 1 WIFI 0A:00:00:00:00:D1 1 "" "" "" "" "" "" bob "" -50 0 1 2; rec 2 WIFI 0A:00:00:00:00:D2 1 "" "" "" "" "" "" bob "" -50 0 1 2; } | CMP "$W/known")
ok "known hostname hidden" "$(count "$out" f) $(printf '%s\n' "$out" | awk '$1=="KNOWN"{print $2}')" "0 1"
printf 'R:0A:00:00:00:00:E1\t1999999999\n' > "$W/known"
two(){ rec 1 WIFI 0A:00:00:00:00:E1 1 "" "" "" "" "" "" "" "" -50 0 1 2; rec 2 WIFI 0A:00:00:00:00:E1 1 "" "" "" "" "" "" "" "" -50 0 1 2; }
ok "known raw MAC (timestamped entry) hidden" "$(count "$(two | CMP "$W/known")" f)" "0"
ok "same device shown when not known"         "$(count "$(two | CMP)" f)" "1"
printf 'H:carol\t100\t200\t2\n' > "$W/hist"
out=$( { rec 1 WIFI 0A:00:00:00:00:F1 1 "" "" "" "" "" "" carol "" -50 0 1 2; rec 2 WIFI 0A:00:00:00:00:F2 1 "" "" "" "" "" "" carol "" -50 0 1 2; } | CMP /dev/null "$W/hist")
ok  "history: 2 prior sessions -> 3" "$(printf '%s\n' "$out" | awk -F'\t' '$1=="f"{print $8}')" "3"
has "identity token emitted" "$out" "k${TAB}H:carol"
# Regression: one phone under several rotated MACs probing overlapping rare networks used to send
# the correlator into an endless loop for some orderings. Each variant must finish within 5 s.
finishes(){ ( CMP < "$1" > "$W/hang.out" 2>&1 ) & local pid=$! waited=0
  while kill -0 $pid 2>/dev/null && [ $waited -lt 50 ]; do sleep 0.1; waited=$((waited+1)); done
  if kill -0 $pid 2>/dev/null; then kill -9 $pid 2>/dev/null; echo hung; else echo "done $(awk '$1=="FLAGGED"{print $2}' "$W/hang.out")"; fi; }
pr(){ rec "$1" WIFI "$2" 1 "" "" "$3" "" "" "" "" "" -50 0 1 2; }
for v in 1 2 3 4 5 6; do
  { pr 1 0A:00:00:00:00:01 "n${v}a"; pr 1 0A:00:00:00:00:02 "n${v}a;x${v}b"; pr 1 0A:00:00:00:00:03 "n${v}a;k${v}c"
    pr 2 0A:00:00:00:00:00 "x${v}b"; pr 2 0A:00:00:00:00:04 "k${v}c;q${v}d"; pr 2 0A:00:00:00:00:05 "q${v}d;x${v}b"; } > "$W/hang$v.in"
  ok "correlator finishes, rotated-MAC chain variant $v" "$(finishes "$W/hang$v.in")" "done 1"
done
# Same Bluetooth name on two devices present at the same time = two devices, not one.
bt(){ rec "$1" BLE "$2" 1 "" "" "" Samsung "[TV] Q60" "" "" "" -60 0 "$3" "$4"; }
out=$( { bt 1 C1:00:00:00:00:01 100 300; bt 1 C1:00:00:00:00:02 120 310; bt 2 C1:00:00:00:00:01 900 990; bt 2 C1:00:00:00:00:02 905 995; } | CMP)
ok "two same-named devices seen together stay separate" "$(count "$out" f)" "2"
out=$( { bt 1 C1:00:00:00:00:01 100 150; bt 2 C1:00:00:00:00:03 900 990; } | CMP)
ok "one device that changed address is still linked by its name" "$(count "$out" f)" "1"
ok "empty input is safe" "$(printf '' | CMP | awk '$1=="FLAGGED"||$1=="CROSS"||$1=="TRACKERS"{printf "%s ", $2}')" "0 0 0 "

echo "== 4 compare end-to-end (report, CSV, history) =="
sessionDir="$W/sess"; mkdir -p "$sessionDir"; cmpAwk="$W/cmpAwk.awk"; knownFile="$W/noknown"; histFile="$W/history.txt"
matchThreshold=2; rssiTol=10; xcorrMin=2; pnlCommon=6; fpCommon=4; xcorrCap=8; histDays=14
rec WIFI 0A:00:00:00:00:01 1 "" "" "" "" "" "" 'dave"s-pc' "" -50 0 1000 1100 "" | sed 's/|$//' > "$sessionDir/snap_01.raw"
rec WIFI 0A:00:00:00:00:02 1 "" "" "" "" "" "" 'dave"s-pc' "" -52 0 1200 1400 "" | sed 's/|$//' > "$sessionDir/snap_02.raw"
printf '1|09:00|Home|1\n2|09:30|Work|1\n' > "$sessionDir/labels.txt"
doCompare >/dev/null 2>&1
report=$(ls "$sessionDir"/identities_*.txt 2>/dev/null | head -1); csv="${report%.txt}.csv"
ok  "report written"            "$([ -s "$report" ] && echo yes)" "yes"
has "report lists snapshot labels" "$(cat "$report" 2>/dev/null)" '#2  09:30  Work'
has "report shows the recurring device" "$(cat "$report" 2>/dev/null)" '2/2 '
ok  "CSV header"                "$(head -1 "$csv" 2>/dev/null)" "kind,seen,snapshots,label,os,radio,mac,mac2,dwell_s,sessions,rssi_gap_db"
has "CSV recurring row, quotes escaped" "$(cat "$csv" 2>/dev/null)" '^recurring,2,2,"dave""s-pc",'
ok  "CSV rows have 11 columns"  "$(awk -F',' 'NR>1 && NF!=11{bad++} END{print bad+0}' "$csv" 2>/dev/null)" "0"
ok  "history created, 1 session" "$(awk -F'\t' '$1 ~ /^H:dave/{print $4}' "$histFile" 2>/dev/null)" "1"
sleep 1; doCompare >/dev/null 2>&1; report=$(ls -t "$sessionDir"/identities_*.txt | head -1)
ok  "Compare twice in one session counts the session once" "$(awk -F'\t' '$1 ~ /^H:dave/{print $4}' "$histFile" 2>/dev/null)" "1"
has "second Compare still shows the device as new"  "$(grep '2/2 ' "$report")" ' new '
rm -f "$sessionDir/history_counted.txt"; sleep 1; doCompare >/dev/null 2>&1; report=$(ls -t "$sessionDir"/identities_*.txt | head -1)
ok  "a later session counts again" "$(awk -F'\t' '$1 ~ /^H:dave/{print $4}' "$histFile" 2>/dev/null)" "2"
has "and the report then says x2" "$(grep '2/2 ' "$report")" ' x2 '
printf 'H:old\t1\t1\t5\n' >> "$histFile"; sleep 1; doCompare >/dev/null 2>&1
ok  "stale history entry expired" "$(grep -c 'H:old' "$histFile")" "0"
printf '1010|AA|-60|1|BB\n1020|CC|-80|0|\n1030|DD|-70|3|\n' > "$sessionDir/rotation.log"; sleep 1; doCompare >/dev/null 2>&1
report=$(ls -t "$sessionDir"/identities_*.txt | head -1)
has "report: rotation experiment totals" "$(tr '\n' ' ' < "$report")" '3 randomized addresses vanished: 1 had exactly one possible successor,    1 had none, 1 had several'
rm -f "$sessionDir"/snap_02.raw; : > "$W/ui.log"; doCompare >/dev/null 2>&1
has "needs two snapshots" "$(cat "$W/ui.log")" 'Need >=2 snapshots'

echo "== 5 live list =="
NOWT=$(date +%s); stale=120; obs="$W/obs"; knownFile="$W/known"; leases="$W/leases"; maxRows=12
printf '%s\n' "$NOWT|0A:11:11:11:11:01|-50|WIFI||||2412|" "$NOWT|00:22:22:22:22:02|-51|WIFI|Cisco|||2412|" \
  "$NOWT|4C:33:33:33:33:03|-52|BLE||Apple|Bobs AirPods||" "$NOWT|DD:DD:DD:DD:DD:04|-53|WIFI||||5180|" \
  "$NOWT|0A:55:55:55:55:05|-90|WIFI||||2412|" "$NOWT|C6:66:66:66:66:06|-45|BLE||Apple|||AirTag [separated]" \
  "$((NOWT-500))|0A:77:77:77:77:07|-40|WIFI||||2412|" > "$obs"
printf 'R:0A:11:11:11:11:01\t%s\nM:00:22:22:22:22:02\nB:Apple:bobs airpods\nH:laptop\n' "$NOWT" > "$knownFile"
printf '1999999999 dd:dd:dd:dd:dd:04 172.16.52.10 Laptop *\n' > "$leases"
hideKnownLive=true; frame=$(liveFrame)
ok  "frame line 1 is the header"   "$(printf '%s\n' "$frame" | head -1)" "#STATS|2 dev 2.4:50% 5:0% 6:0% BT:50% +4 known"
ok  "strongest first, tag typed"   "$(printf '%s\n' "$frame" | sed -n 2p)" "-45|C6:66:66:66:66:06|TAG|AirTag [separated]"
ok  "weakest last"                 "$(printf '%s\n' "$frame" | tail -1)" "-90|0A:55:55:55:55:05|WIFI|Unknown"
ok  "stale device dropped"         "$(printf '%s\n' "$frame" | grep -c '77:07')" "0"
ok  "wrappers agree with the frame" "$(bandStats)#$(liveSnapshotRows | wc -l | tr -d ' ')" "2 dev 2.4:50% 5:0% 6:0% BT:50% +4 known#2"
hideKnownLive=false
ok  "hideKnownLive=false shows all" "$(liveSnapshotRows | wc -l | tr -d ' ')" "6"
: > "$obs"; ok "empty list header" "$(liveFrame)" "#STATS|0 dev"

echo "== 6 known list upkeep =="
knownMacDays=14
printf 'R:AA:AA:AA:AA:AA:01\t%s\nR:AA:AA:AA:AA:AA:01\t%s\nR:AA:AA:AA:AA:AA:02\t%s\nR:AA:AA:AA:AA:AA:03\nH:laptop\nH:laptop\nM:00:22:22:22:22:02\n' \
  "$((NOWT-86400))" "$((NOWT-100))" "$((NOWT-20*86400))" > "$knownFile"
pruneKnown; k=$(cat "$knownFile")
ok  "duplicates removed, newest stamp kept" "$(printf '%s\n' "$k" | grep -c 'AA:01')#$(printf '%s\n' "$k" | awk -F'\t' '$1 ~ /AA:01/{print $2}')" "1#$((NOWT-100))"
ok  "20-day-old raw MAC forgotten"  "$(printf '%s\n' "$k" | grep -c 'AA:02')" "0"
has "legacy raw MAC gets a stamp"   "$k" "R:AA:AA:AA:AA:AA:03${TAB}[0-9]"
ok  "stable entries kept once"      "$(printf '%s\n' "$k" | grep -c '^H:laptop$')#$(printf '%s\n' "$k" | grep -c '^M:')" "1#1"
printf '%s\n' "$NOWT|AA:AA:AA:AA:AA:05|-50|WIFI||||2412|" > "$obs"
printf 'R:AA:AA:AA:AA:AA:05\t%s\nR:AA:AA:AA:AA:AA:06\t%s\n' "$((NOWT-20*86400))" "$((NOWT-20*86400))" > "$knownFile"; pruneKnown
ok  "old raw MAC still in view is kept and re-dated" "$(awk -F'\t' -v n="$NOWT" '$1 ~ /AA:05/ && $2>=n {print "fresh"}' "$knownFile")" "fresh"
ok  "old raw MAC no longer in view expires"  "$(grep -c 'AA:06' "$knownFile")" "0"
: > "$obs"
knownMacDays=0; printf 'R:AA:AA:AA:AA:AA:02\t5\n' > "$knownFile"; pruneKnown
ok  "knownMacDays=0 keeps forever"  "$(grep -c 'AA:02' "$knownFile")" "1"
knownMacDays=14; : > "$knownFile"
printf '%s\n' "$NOWT|4C:33:33:33:33:03|-52|BLE||Apple|Bobs AirPods||" "$NOWT|00:22:22:22:22:02|-51|WIFI|Cisco|||2412|" "$NOWT|0A:55:55:55:55:05|-60|WIFI||||2412|" > "$obs"
markKnown 4C:33:33:33:33:03; markKnown 00:22:22:22:22:02; k=$(cat "$knownFile")
has "mark known: raw MAC + stamp"  "$k" "R:4C:33:33:33:33:03${TAB}[0-9]"
has "mark known: BLE name token"   "$k" '^B:Apple:bobs airpods$'
has "mark known: stable WiFi MAC"  "$k" '^M:00:22:22:22:22:02$'
hasnt "mark known: no M: for a BLE address" "$k" '^M:4C'
printf '%s\n' "$NOWT|C1:00:00:00:00:01|-52|BLE||Samsung|[TV] Q60||" "$NOWT|C1:00:00:00:00:02|-58|BLE||Samsung|[TV] Q60||" >> "$obs"
markKnown C1:00:00:00:00:01; k=$(cat "$knownFile")
has   "mark known: the marked TV's address is stored"   "$k" "R:C1:00:00:00:00:01"
hasnt "mark known: a name two devices share is not stored" "$k" '^B:Samsung'
hideKnownLive=true
ok "the other same-named TV stays visible" "$(liveSnapshotRows | grep -c 'C1:00:00:00:00:02')" "1"
# Learn known here: never bulk-learns tracker tags, never stores a name shared by two devices
buildRecords(){ printf '%s\n' 'BLE|4C:33:33:33:33:03|1||||Apple|Bobs Buds|AirPods Pro||iOS/macOS|-52|0|1|2' \
  'BLE|C1:00:00:00:00:01|1||||Samsung|[TV] Q60|Samsung||Android(Sam)|-52|0|1|2' 'BLE|C1:00:00:00:00:02|1||||Samsung|[TV] Q60|Samsung||Android(Sam)|-58|0|1|2' \
  'BLE|C6:66:66:66:66:06|1||||Apple||AirTag [separated]||tag|-45|0|1|2' 'WIFI|00:22:22:22:22:02|0|Cisco||||||office-pc||-60|0|1|2' > "$1"; }
snapLock(){ :; }; snapUnlock(){ :; }; : > "$knownFile"; : > "$obs"
PROMPT(){ printf '%s\n' "$*" > "$W/learn.txt"; }; learnKnown; PROMPT(){ :; }; k=$(cat "$knownFile")
hasnt "learn: tracker tag is not whitelisted"       "$k" 'C6:66:66:66:66:06'
has   "learn: says how many tags were left out"     "$(cat "$W/learn.txt")" '1 tracker tag(s) in view were NOT learned'
has   "learn: counts only the devices learned"      "$(cat "$W/learn.txt")" 'Learned 4 devices'
has   "learn: unique name kept"                     "$k" '^B:Apple:bobs buds$'
hasnt "learn: shared name not stored"               "$k" '^B:Samsung'
ok    "learn: both TVs still hidden by address"     "$(printf '%s\n' "$k" | grep -c '^R:C1:00')" "2"
has   "learn: hostname and fixed MAC kept"          "$(printf '%s' "$k" | tr '\n' ';')" 'H:office-pc;M:00:22:22:22:22:02'
printf '%s\n' "$NOWT|4C:33:33:33:33:03|-52|BLE||Apple|Bobs AirPods||" "$NOWT|00:22:22:22:22:02|-51|WIFI|Cisco|||2412|" "$NOWT|0A:55:55:55:55:05|-60|WIFI||||2412|" > "$obs"
: > "$knownFile"; markKnown 4C:33:33:33:33:03; markKnown 00:22:22:22:22:02
ok  "marked devices leave the live list" "$(liveSnapshotRows | cut -d'|' -f2)" "0A:55:55:55:55:05"

echo "== 7 tracker alert + signal bar =="
alertedTags="$W/alerted"; : > "$W/ui.log"
tagHoldMins=20
rows='-45|C6:66:66:66:66:06|TAG|AirTag [separated]
-50|C6:66:66:66:66:07|TAG|AirTag
-52|C6:66:66:66:66:08|TAG|AirTag [persistent]
-55|00:22:22:22:22:02|WIFI|Cisco'
checkTagAlerts "$rows"; checkTagAlerts "$rows"
ok "separated tag alerts exactly once" "$(grep -c 'TRACKER TAG away' "$W/ui.log")" "1"
ok "persistent-address tag alerts once, with the reason" "$(grep -c 'TRACKER TAG same address 20+ min' "$W/ui.log")#$(grep -c VIBRATE "$W/ui.log")" "1#2"
hasnt "near-owner tag does not alert"  "$(cat "$W/ui.log")" '66:07'
ok "bar strong" "$(makeBar -30)" "##########"; ok "bar mid" "$(makeBar -60)" "#####....."
ok "bar weak"   "$(makeBar -90)" "#........."; ok "bar rejects junk" "$(makeBar --)$(makeBar xx)$(makeBar '')" "------------------------------"

echo "== 7b database reads survive the recon daemon's locks =="
if command -v sqlite3 >/dev/null 2>&1 && command -v timeout >/dev/null 2>&1; then
  eval "$(sed -n '/^dbQuery() {/,/^}/p' "$PAYLOAD")"
  DB="$W/lock.db"; sqlite3 "$DB" "CREATE TABLE t(a); INSERT INTO t VALUES(41),(42);"
  ok "plain read"                         "$(dbQuery "$DB" 'SELECT count(*) FROM t;')" "2"
  ( echo "BEGIN EXCLUSIVE;"; sleep 6; echo "COMMIT;" ) | sqlite3 "$DB" & locker=$!; sleep 1
  ok "direct read is refused while locked" "$(sqlite3 "$DB" 'SELECT count(*) FROM t;' 2>&1 | grep -c 'locked')" "1"
  ok "dbQuery still returns the data"      "$(dbQuery "$DB" 'SELECT count(*) FROM t;')" "2"
  wait $locker 2>/dev/null
  ok "a missing table is still an error"   "$(dbQuery "$DB" 'SELECT 1 FROM nope;' >/dev/null; echo $?)" "1"
else echo "   (skipped: needs sqlite3 + timeout - runs on the Pineapple)"; fi

# (helper defined outside the quoted test line: bash 3.2 mangles a {..,..} inside "$( )")
funcBody(){ sed -n "/^$1() {/,/^}/p" "$PAYLOAD"; }
loopGuards=""; for f in bgCollector bgRenderer bgAutoSnap bgFinder; do loopGuards="$loopGuards$(funcBody $f | grep -c 'parentGone && exit 0') "; done
ok "every background loop ends itself when the payload is gone" "$loopGuards" "1 1 1 1 "
# Screen-fit: the radar header (build tag + stats) must stay within the Pager's 52 columns even
# with 3-digit counts, and pop-up titles / options within the ~22 the list shows.
ok "radar header fits 52 columns in a busy scene" "$(awk 'BEGIN{ s=sprintf("%d dev 2.4:%d%% 5:%d%% 6:%d%% BT:%d%% +%d known",188,100,14,0,52,147); print (length("rc12 " s)<=52) ? "fits" : "too long " length("rc12 " s) }')" "fits"
ok "pop-up titles fit (21) and options fit (23)" "$(grep 'LIST_PICKER "' "$PAYLOAD" | sed 's/.*LIST_PICKER "\([^"]*\)".*/\1/' | sed 's/\${mac: -8}/XX:XX:XX/' | awk 'length($0)>21{n++} END{print n+0}')#$( { grep -E 'LIST_PICKER "|options\+=\(' "$PAYLOAD" | grep -o '"[^"$]*"'; grep -o 'Item="[^"]*"' "$PAYLOAD" | sed 's/^Item=//; s/\${autoSnapMins}/30/'; } | awk 'length($0)-2>23{n++} END{print n+0}')" "0#0"

echo "== 8 device list -> details -> action menu =="
ok "no on-screen recon.db integrity warning (error log only)" "$(grep -c 'LOG [a-z]* "WARNING: recon.db failed' "$PAYLOAD")#$(grep -c 'recon.db quick_check says' "$PAYLOAD")" "0#1"
ok "tracker rules exist exactly once" "$(grep -c 'function tracker' "$PAYLOAD")" "1"
echo "== 8a device details screen =="
trackerAwk="$W/trackerAwk.awk"; snapAwk="$W/snapAwk.awk"; iefp="$W/iefp"; seqf="$W/seqf"; blue5Db=x
PROMPT(){ printf '%s\n' "$*" > "$W/detail.txt"; }
reconQuery(){ echo "homenet,cafe"; }; dbQuery(){ printf '%s\n' "$BTROW_FIXTURE"; }
printf '%s\n' "$NOWT|C6:66:66:66:66:06|-45|BLE||Apple|||AirTag [separated]" "$NOWT|4C:33:33:33:33:03|-52|BLE||Apple|Buds||" "$NOWT|00:22:22:22:22:02|-60|WIFI|Cisco|||5180|" > "$obs"
printf '002222222202|O:1,2#x\n' > "$iefp"; printf '002222222202|1234\n' > "$seqf"; printf '1999999999 00:22:22:22:22:02 172.16.52.9 office-pc *\n' > "$leases"
BTROW_FIXTURE=""; showDeviceDetailLive 00:22:22:22:22:02 WIFI; d=$(cat "$W/detail.txt")
has "wifi: vendor, band, signal"   "$(printf '%s' "$d" | tr '\n' ';')" 'Vendor: Cisco;.*Signal: -60 dBm;Seen via: WIFI;Band: 5GHz'
has "wifi: fixed MAC noted"        "$d" '(global / real)'
has "wifi: hostname, fp, seq, PNL" "$(printf '%s' "$d" | tr '\n' ';')" 'Hostname: office-pc;WiFi-FP: O:1,2#x;WiFi-seq: 1234 .*Probed(PNL): homenet,cafe'
hasnt "wifi: no Bluetooth lines"   "$d" 'BT-addr'
BTROW_FIXTURE='1|4C00121910AA||'; showDeviceDetailLive C6:66:66:66:66:06 TAG; d=$(cat "$W/detail.txt")
has "tag: type with separated note" "$d" 'Type: AirTag \[separated\]  << tracker tag'
has "tag: random BT address"       "$d" 'BT-addr: random'
printf '%s\n' "$NOWT|C6:66:66:66:66:06|-45|BLE||Apple|||AirTag [persistent]" >> "$obs"; tagHoldMins=20; showDeviceDetailLive C6:66:66:66:66:06 TAG
has "tag: persistent address explained" "$(cat "$W/detail.txt")" 'Address: unchanged 20+ min'
d=$(cat "$W/detail.txt")
hasnt "tag: no Wi-Fi-style MAC line" "$d" 'global\|randomized/private'
hasnt "tag: no OS guess, no PNL"   "$d" 'Likely OS\|Probed'
BTROW_FIXTURE='0|4C000719010E2055A8B1||'; showDeviceDetailLive 4C:33:33:33:33:03 BLE; d=$(cat "$W/detail.txt")
has "BT: OS family from the shared decoder" "$d" 'Likely OS: iOS/macOS'
has "BT: AirPods model + battery"  "$(printf '%s' "$d" | tr '\n' ';')" 'Type: AirPods Pro;Battery: buds ~100% / ~80%, case ~10% (approx.)'
has "BT: name line"                "$d" 'BLE: Apple Buds'
has "BT: public address, no Wi-Fi-style line" "$(printf '%s' "$d" | tr '\n' ';')" 'MAC: 4C:33:33:33:33:03;Vendor\|MAC: 4C:33:33:33:33:03;Likely'
PROMPT(){ :; }; : > "$leases"

echo "== 8b menus =="
{ sed -n '/^deviceBrowser() {/,/^}/p;/^deviceActions() {/,/^}/p' "$PAYLOAD"; } > "$W/menus.sh"; . "$W/menus.sh"
Q="$W/queue"; T="$W/trace"
LIST_PICKER(){ local pickd; pickd=$(head -1 "$Q"); sed 1d "$Q" > "$Q.t"; mv "$Q.t" "$Q"; [ -z "$pickd" ] && return 1
  local last="${!#}"; echo "MENU[$1] n=$(( $# - 2 )) default=[$last] -> $pickd" >> "$T"; echo "$pickd"; }
showDeviceDetailLive(){ echo "DETAIL $1 $2" >> "$T"; }; findTag(){ echo "FIND $1" >> "$T"; }
ringSelected(){ echo "RING $1" >> "$T"; return 1; }; readTagInfo(){ echo "READ $1" >> "$T"; return 1; }
probeDevice(){ echo "PROBE $1" >> "$T"; return 1; }; activeOffMsg(){ echo "ACTIVE-OFF" >> "$T"; }
: > "$knownFile"; hideKnownLive=true
printf '%s\n' "$NOWT|C6:66:66:66:66:06|-45|BLE||Apple|||AirTag" "$NOWT|4C:33:33:33:33:03|-52|BLE||Apple|Buds||" "$NOWT|00:22:22:22:22:02|-60|WIFI|Cisco|||2412|" > "$obs"
TAGROW=$(printf '%4s %s %s %s' -45 T 66:66:06 AirTag); BTROW=$(printf '%4s %s %s %s' -52 B 33:33:03 Buds); WIFIROW=$(printf '%4s %s %s %s' -60 W 22:22:02 Cisco)
activeFp=false; : > "$T"
printf '%s\n' "$TAGROW" "Find (passive)" "Ring (ACTIVE)" "Back" "$BTROW" "Back" "$WIFIROW" "Mark as known (hide)" "" > "$Q"; deviceBrowser
t=$(cat "$T")
has "tag: details then tag actions"     "$t" 'DETAIL C6:66:66:66:66:06 TAG'
has "tag menu: 5 items, Back preselected" "$t" 'MENU\[Device 66:66:06\] n=5 default=\[Back\] -> Find'
has "find runs"                         "$t" 'FIND C6:66:66:66:66:06'
has "ring blocked while passive"        "$t" 'ACTIVE-OFF'
has "BT passive: only Mark/Back"        "$t" 'MENU\[Device 33:33:03\] n=2 '
hasnt "no probe while passive"          "$t" 'PROBE'
has "wifi device can be marked known"   "$(cat "$knownFile")" 'R:00:22:22:22:22:02'
ok  "marked device gone from the live list" "$(liveSnapshotRows | grep -c '22:22:02')" "0"
activeFp=true; : > "$T"; : > "$knownFile"
printf '%s\n' "$BTROW" "Probe (ACTIVE)" "Back" "$TAGROW" "Ring (ACTIVE)" "Read info (ACTIVE)" "Back" "" > "$Q"; deviceBrowser
t=$(cat "$T")
has "BT active: Probe offered"          "$t" 'MENU\[Device 33:33:03\] n=3 default=\[Back\] -> Probe'
has "probe runs"                        "$t" 'PROBE 4C:33:33:33:33:03'
has "ring runs in active mode"          "$t" 'RING C6:66:66:66:66:06'
hasnt "no false active-off after a failed ring" "$t" 'ACTIVE-OFF'

echo "======================================"
echo "RESULT: PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
