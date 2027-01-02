#!/bin/sh
# Tests for the detection core. Needs a JDK (11+), awk and python3; no Android SDK and no radio.
#   1. differential: the Java decoder must classify thousands of adverts exactly as the Pineapple
#      payload's awk rules (tests/reference.awk) do
#   2. behaviour: live list, alerts, known devices, snapshots, Compare, history, demo feed
#   3. every JSON document the screen receives must parse
set -e
cd "$(dirname "$0")/.."
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
javac -Xlint:-options --release 11 -d "$W/classes" src/org/slipperypickle/core/*.java tests/CoreTest.java
python3 - "$W/cases.tsv" <<'PY'
import random, sys
random.seed(20261230); H="0123456789ABCDEF"
def rh(n): return "".join(random.choice(H) for _ in range(n*2))
def sd(uuid, data): return "%02X16%s%s%s" % (len(data)//2+3, uuid[2:], uuid[:2], data)
mfrs=["","4C00","4C0012","4C001219","4C00121910","4C00120200","4C0012022000","4C0012193000","4C000719010E20","4C0007190114","4C0007","7500","0600","027D","7D02","8F03","038F","2D01"]
uu=["FD5A","FEED","FE33","FA25","FEAA","FCB2","FE95","FE2C","FD6F","FD69","1234"]
out=[]
for _ in range(6000):
    m=random.choice(mfrs); m+= rh(random.randint(0,14)) if m and random.random()<.8 else ""
    if random.random()<.15: m=rh(random.randint(0,12))
    s=""
    for _ in range(random.choice([0,0,1,1,2,3])):
        u=random.choice(uu); d=random.choice(["","10","13","17","0200","0201","40","41","0100","0101","01","FF"])+ (rh(random.randint(0,4)) if random.random()<.5 else "")
        s+=sd(u,d)
    if random.random()<.08: s=s[:random.randrange(0,len(s)+1,2)]    # truncated structures (whole bytes: hex of bytes is never odd)
    if random.random()<.05: s="00"+s
    v=",".join(random.sample(uu, random.choice([0,0,1,2])))
    out.append("%s\t%s\t%s" % (m,s,v))
open(sys.argv[1],"w").write("\n".join(out)+"\n")
PY
awk -f tests/reference.awk "$W/cases.tsv" > "$W/awk.out"
java -cp "$W/classes" CoreTest decode "$W/cases.tsv" > "$W/java.out"
if cmp -s "$W/awk.out" "$W/java.out"; then
  echo "decoder matches the payload's rules on $(wc -l < "$W/cases.tsv" | tr -d ' ') adverts ($(sort -u "$W/awk.out" | wc -l | tr -d ' ') distinct results)"
else
  echo "FAIL: decoder differs from the payload's rules:"; paste "$W/cases.tsv" "$W/awk.out" "$W/java.out" | awk -F'\t' '$4!=$5' | head -5; exit 1
fi
# Wi-Fi fingerprint: same text as the payload's capture script for 400 generated probe requests
python3 - "$W" <<'PY'
import random, sys
random.seed(20261231); W=sys.argv[1]
hexl=open(W+"/frames.hex","w"); dump=open(W+"/frames.txt","w")
for i in range(400):
    sa="%012x" % (0x020000000000 + i)
    rt = "0000080000000000" if i % 2 else "00000f002e000000" + "00" + "02" + "8509a000" + "c4"
    body=""
    for _ in range(random.randint(0,9)):
        tag=random.choice([0,1,3,45,50,107,127,191,221,255,random.randint(1,255)]); ln=random.randint(0,12)
        body+="%02x%02x%s" % (tag, ln, "".join(random.choice("0123456789abcdef") for _ in range(ln*2)))
    if random.random()<.15: body+="2d09aabb"                      # a last element cut short
    frame=rt+"40000000"+"ffffffffffff"+sa+"ffffffffffff"+"%04x" % random.randint(0,65535)+body
    hexl.write(frame+"\n")
    dump.write("12:00:00.000000 1.0 Mb/s 2437 MHz BSSID:ff:ff:ff:ff:ff:ff DA:ff:ff:ff:ff:ff:ff SA:%s Probe Request () [1.0 Mbit]\n" % ":".join(sa[k:k+2] for k in range(0,12,2)))
    for off in range(0,len(frame),32):
        chunk=frame[off:off+32]; dump.write("\t0x%04x:  %s\n" % (off//2, " ".join(chunk[k:k+4] for k in range(0,len(chunk),4))))
PY
awk -f tests/reference_fp.awk "$W/frames.txt" > "$W/fp_awk.out"
java -cp "$W/classes" CoreTest fp "$W/frames.hex" > "$W/fp_java.out"
if cmp -s "$W/fp_awk.out" "$W/fp_java.out"; then
  echo "Wi-Fi fingerprint matches the payload's rule on $(wc -l < "$W/fp_awk.out" | tr -d ' ') probe requests"
else
  echo "FAIL: Wi-Fi fingerprint differs from the payload's rule:"; diff "$W/fp_awk.out" "$W/fp_java.out" | head -6; exit 1
fi
java -cp "$W/classes" CoreTest "$W/json.txt"
python3 -c "
import json,sys
n=0
for line in open(sys.argv[1]):
    json.loads(line); n+=1
print('all %d JSON documents parse' % n)" "$W/json.txt"
