#!/bin/sh
# Capture the WiFi Pineapple Pager's screen as a PNG (for docs / bug reports).
#   usage:  tools/screenshot.sh <out.png> [host]        (host defaults to 172.16.52.1)
# Runs on your computer, not on the Pineapple. Needs ssh and python3. It reads the display's
# framebuffer (/dev/fb0: 222x480, 16-bit RGB565, mounted sideways) and writes a 480x222 PNG.
# CHECK THE IMAGE BEFORE SHARING IT: screens show real MAC addresses, hostnames and network names.
out="${1:?usage: tools/screenshot.sh <out.png> [host]}"; host="${2:-172.16.52.1}"
# With FB_B64=<file> the framebuffer is read from a saved base64 dump instead of over ssh.
if [ -n "$FB_B64" ]; then cat "$FB_B64"; else ssh "root@$host" 'cat /dev/fb0 | base64'; fi | python3 -c '
import sys, base64, zlib, struct
W, H = 222, 480
raw = base64.b64decode("".join(sys.stdin.read().split()))
if len(raw) < W * H * 2: sys.exit("short framebuffer read: %d bytes" % len(raw))
px = []
for i in range(0, W * H * 2, 2):
    v = raw[i] | (raw[i + 1] << 8)
    px.append(bytes((((v >> 11) & 31) * 255 // 31, ((v >> 5) & 63) * 255 // 63, (v & 31) * 255 // 31)))
rows = [b"".join(px[x * W + (W - 1 - y)] for x in range(H)) for y in range(W)]   # rotate to landscape
def chunk(tag, data): return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff)
open(sys.argv[1], "wb").write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", H, W, 8, 2, 0, 0, 0))
    + chunk(b"IDAT", zlib.compress(b"".join(b"\x00" + r for r in rows), 9)) + chunk(b"IEND", b""))
print("wrote", sys.argv[1])
' "$out"
