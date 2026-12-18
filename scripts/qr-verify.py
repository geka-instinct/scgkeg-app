#!/usr/bin/env python3
"""Independent QR decode verification (ZXing via zxing-cpp).

Payloads are constructed here independently (including Wi-Fi
escaping), rendered by the vendored Nayuki Java code exactly as
the app renders, then decoded by ZXing and compared byte-exact.
"""
import subprocess, sys, pathlib
from PIL import Image
import zxingcpp

JDK = pathlib.Path.home() / "workspace/android-toolchain/jdk/bin"
SRC = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/java/io/nayuki/qrcodegen"
OUT = pathlib.Path("/tmp/qrverify"); OUT.mkdir(exist_ok=True)

def escape_wifi(v):
    return "".join("\\" + c if c in '\\;,:"' else c for c in v)

cases = {
    "registration": "http://192.168.43.1/cgi-bin/register",
    "registration-long": "http://192.168.123.254/cgi-bin/register",
    "wifi": "WIFI:T:WPA;S:%s;P:%s;;" % (
        escape_wifi("GEKA;Home:5G"), escape_wifi('p@ss;word:,\\"x')),
    "wifi-open": "WIFI:T:nopass;S:%s;;" % escape_wifi("Cafe,Guest"),
}

subprocess.run([str(JDK/"javac"), "-d", str(OUT),
                *[str(p) for p in sorted(SRC.glob("*.java"))],
                str(pathlib.Path(__file__).parent/"QrHostTest.java")], check=True)

ok = True
for name, payload in cases.items():
    png = OUT / f"{name}.png"
    r = subprocess.run([str(JDK/"java"), "-cp", str(OUT), "QrHostTest",
                        payload, str(png)], check=True,
                       capture_output=True, text=True)
    results = zxingcpp.read_barcodes(Image.open(png))
    decoded = results[0].text if results else None
    match = decoded == payload
    ok = ok and match
    print(f"{name}: payload={payload!r}")
    print(f"  {r.stdout.strip()}")
    print(f"  decoded={decoded!r} exact_match={match}")
print("QR-VERIFY-OK" if ok else "QR-VERIFY-FAILED")
sys.exit(0 if ok else 1)
