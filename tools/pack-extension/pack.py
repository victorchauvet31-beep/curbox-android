#!/usr/bin/env python3
"""Packs extension/src into a signed CRX3 file and writes its update manifest.

Usage: pack.py KEY.pem  (an RSA key kept outside the repository; its hash is the extension ID)
Raise "version" in the manifest before packing a change, or browsers keep the old one.
"""
import hashlib, io, json, pathlib, struct, subprocess, sys, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2] / "extension"
BASE_URL = "https://raw.githubusercontent.com/victorchauvet31-beep/curbox-android/feature/auto-revert/extension/dist"


def varint(n):
    out = bytearray()
    while n > 0x7F:
        out.append(n & 0x7F | 0x80)
        n >>= 7
    out.append(n)
    return bytes(out)


def field(number, data):
    return varint(number << 3 | 2) + varint(len(data)) + data


key = sys.argv[1]
public = subprocess.run(["openssl", "rsa", "-in", key, "-pubout", "-outform", "DER"],
                        check=True, capture_output=True).stdout
crx_id = hashlib.sha256(public).digest()[:16]
extension_id = "".join(chr(ord("a") + int(c, 16)) for c in crx_id.hex())

buffer = io.BytesIO()
with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
    for path in sorted((ROOT / "src").iterdir()):
        archive.writestr(zipfile.ZipInfo(path.name), path.read_bytes(), zipfile.ZIP_DEFLATED)
body = buffer.getvalue()

signed = field(1, crx_id)
message = b"CRX3 SignedData\x00" + struct.pack("<I", len(signed)) + signed + body
signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", key],
                           input=message, check=True, capture_output=True).stdout
header = field(2, field(1, public) + field(2, signature)) + field(10000, signed)

(ROOT / "dist" / "noimages.crx").write_bytes(
    b"Cr24" + struct.pack("<II", 3, len(header)) + header + body)
version = json.loads((ROOT / "src" / "manifest.json").read_text())["version"]
(ROOT / "dist" / "update.xml").write_text(f"""<?xml version="1.0" encoding="UTF-8"?>
<gupdate xmlns="http://www.google.com/update2/response" protocol="2.0">
  <app appid="{extension_id}">
    <updatecheck codebase="{BASE_URL}/noimages.crx" version="{version}" />
  </app>
</gupdate>
""")
print(extension_id)
