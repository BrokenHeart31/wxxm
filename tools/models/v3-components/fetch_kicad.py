"""Fetch a finite, versioned subset of the KiCad 3D library. No executable downloads."""
from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import json
from pathlib import Path
import urllib.request

TAG = "9.0.0"
BASE = f"https://gitlab.com/kicad/libraries/kicad-packages3D/-/raw/{TAG}/"
LICENSE = "https://www.kicad.org/libraries/license/"
PACKAGES = {
    "R0402": "Resistor_SMD.3dshapes/R_0402_1005Metric",
    "C0402": "Capacitor_SMD.3dshapes/C_0402_1005Metric",
    "R0603": "Resistor_SMD.3dshapes/R_0603_1608Metric",
    "C0603": "Capacitor_SMD.3dshapes/C_0603_1608Metric",
    "QFN32": "Package_DFN_QFN.3dshapes/QFN-32-1EP_5x5mm_P0.5mm_EP3.3x3.3mm",
    "QFN48": "Package_DFN_QFN.3dshapes/QFN-48-1EP_7x7mm_P0.5mm_EP5.15x5.15mm",
    "BGA100": "Package_BGA.3dshapes/BGA-100_6.0x6.0mm_Layout11x11_P0.5mm_Ball0.3mm_Pad0.25mm_NSMD",
    "USBC": "Connector_USB.3dshapes/USB_C_Receptacle_GCT_USB4105-xx-A_16P_TopMnt_Horizontal",
    "FPC20": "Connector_FFC-FPC.3dshapes/Hirose_FH12-20S-0.5SH_1x20-1MP_P0.50mm_Horizontal",
    "FPC30": "Connector_FFC-FPC.3dshapes/Hirose_FH12-30S-0.5SH_1x30-1MP_P0.50mm_Horizontal",
    "SOT23": "Package_TO_SOT_SMD.3dshapes/SOT-23",
    "INDUCTOR": "Inductor_SMD.3dshapes/L_TDK_SLF6025",
    "SMD_LED": "LED_SMD.3dshapes/LED_0603_1608Metric",
}


def download(url: str, limit: int = 20_000_000) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "wxxm-asset-intake/3"})
    with urllib.request.urlopen(req, timeout=35) as response:
        data = response.read(limit + 1)
        if response.status != 200 or len(data) > limit:
            raise ValueError(f"invalid HTTP response: {response.status}, {len(data)}")
        return data


def fetch(key: str, path: str, directory: Path, ext: str) -> dict:
    url = BASE + path + ext
    target = directory / (key + ext)
    try:
        data = download(url)
        signature = b"ISO-10303-21;" if ext == ".step" else b"#VRML V2.0 utf8"
        if not data.lstrip().startswith(signature):
            raise ValueError("source is not a valid STEP/VRML byte stream")
        target.write_bytes(data)
        return {"key": key, "path": path + ext, "url": url, "bytes": len(data),
                "sha256": hashlib.sha256(data).hexdigest(), "file": target.name}
    except Exception as error:
        return {"key": key, "path": path + ext, "url": url, "error": str(error)}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    args.directory.mkdir(parents=True, exist_ok=True)
    records = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as executor:
        jobs = [executor.submit(fetch, key, path, args.directory, ext)
                for key, path in PACKAGES.items() for ext in (".step", ".wrl")]
        for job in concurrent.futures.as_completed(jobs):
            row = job.result()
            if "error" in row:
                for _ in range(2):
                    row = fetch(row["key"], PACKAGES[row["key"]], args.directory, Path(row["path"]).suffix)
                    if "error" not in row:
                        break
            records.append(row)
            print(row, flush=True)
    lock = json.loads(Path(__file__).with_name("source-lock.json").read_text(encoding="utf-8"))
    expected = {row["path"]: row["sha256"] for row in lock["sources"]}
    actual = {row["path"]: row.get("sha256") for row in records}
    if expected != actual:
        raise ValueError("download failed or source differs from the reviewed SHA-256 source lock")
    (args.directory / "source-manifest.json").write_text(json.dumps({
        "author": "KiCad library contributors", "license": "CC BY-SA 4.0 (KiCad electronic-design exception)",
        "license_url": LICENSE, "version": TAG, "sources": sorted(records, key=lambda item: item["path"]),
    }, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
