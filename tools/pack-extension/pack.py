#!/usr/bin/env python3
"""Packs extension/src into a signed CRX3 file and writes its update manifest.

Usage: pack.py KEY.pem [UNPACKED_DIR]  (an RSA key kept outside the repository; its hash is the
extension ID)
Raise "version" in the manifest before packing a change, or browsers keep the old one.
"""
import hashlib, io, json, pathlib, re, struct, subprocess, sys, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2] / "extension"
BASE_URL = "https://raw.githubusercontent.com/victorchauvet31-beep/curbox-android/feature/auto-revert/extension/dist/v2"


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

CATEGORIES = ("ads", "adult", "gambling", "social", "fakenews")


def rulesets():
    """The ready made lists as browser rules: one set to block pages, videos or images."""
    manifest = json.loads((ROOT / "src" / "manifest.json").read_text())
    files, resources = {}, []
    block_page = f"chrome-extension://{extension_id}/block.html#\\0"
    for name in CATEGORIES:
        text = (ROOT / "lists" / f"{name}.txt").read_text()
        files[f"lists/{name}.txt"] = text.encode()
        domains = sorted({line.strip().lower() for line in text.splitlines()
                          if re.fullmatch(r"[a-z0-9_-]+(\.[a-z0-9_-]+)+", line.strip().lower())})
        rules = {
            "page": {"action": {"type": "redirect", "redirect": {"regexSubstitution": block_page}},
                     "condition": {"regexFilter": "^https?://.*", "requestDomains": domains,
                                   "resourceTypes": ["main_frame"]}},
            "videos": {"action": {"type": "block"},
                       "condition": {"initiatorDomains": domains, "resourceTypes": ["media"]}},
            "images": {"action": {"type": "block"},
                       "condition": {"initiatorDomains": domains, "resourceTypes": ["image"]}},
        }
        for kind, rule in rules.items():
            path = f"rules/{name}-{kind}.json"
            files[path] = json.dumps([{"id": 1, "priority": 1, **rule}], separators=(",", ":")).encode()
            resources.append({"id": f"{name}-{kind}", "enabled": False, "path": path})
    # Where the browser looks for newer versions.
    manifest["update_url"] = f"{BASE_URL}/update.xml"
    manifest["declarative_net_request"] = {"rule_resources": resources}
    files["manifest.json"] = json.dumps(manifest, indent=2).encode()
    return files


(ROOT / "dist" / "v2").mkdir(parents=True, exist_ok=True)
files = {path.name: path.read_bytes() for path in (ROOT / "src").iterdir()}
files.update(rulesets())

buffer = io.BytesIO()
with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
    for name in sorted(files):
        archive.writestr(zipfile.ZipInfo(name), files[name], zipfile.ZIP_DEFLATED)
if len(sys.argv) > 2:  # Also write the unpacked extension, to try it in a desktop browser.
    for name, data in files.items():
        target = pathlib.Path(sys.argv[2]) / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
body = buffer.getvalue()

signed = field(1, crx_id)
message = b"CRX3 SignedData\x00" + struct.pack("<I", len(signed)) + signed + body
signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", key],
                           input=message, check=True, capture_output=True).stdout
header = field(2, field(1, public) + field(2, signature)) + field(10000, signed)

(ROOT / "dist" / "v2" / "noimages.crx").write_bytes(
    b"Cr24" + struct.pack("<II", 3, len(header)) + header + body)
version = json.loads((ROOT / "src" / "manifest.json").read_text())["version"]
(ROOT / "dist" / "v2" / "update.xml").write_text(f"""<?xml version="1.0" encoding="UTF-8"?>
<gupdate xmlns="http://www.google.com/update2/response" protocol="2.0">
  <app appid="{extension_id}">
    <updatecheck codebase="{BASE_URL}/noimages.crx" version="{version}" />
  </app>
</gupdate>
""")
print(extension_id)
