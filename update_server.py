#!/usr/bin/env python3
"""Minimal local LAN OTA server for XiaomiVNFixer.apk (stdlib only, auto-detects new builds)."""
from __future__ import annotations

import atexit
import hashlib
import html
import json
import re
import subprocess
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from socketserver import ThreadingMixIn
from typing import Optional

DOWNLOADS_DIR = Path.home() / "Downloads"
NOTES_PATH = Path(__file__).resolve().parent / "update_notes.txt"
AAPT2_PATH = Path.home() / "Library/Android/sdk/build-tools/35.0.0/aapt2"
PORT = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else 8765

VERSION_CODE_RE = re.compile(r"versionCode='(\d+)'")
VERSION_NAME_RE = re.compile(r"versionName='([^']+)'")

_cache_key: Optional[tuple[str, float, int, float]] = None
_cached_meta: Optional[dict] = None


def find_latest_apk() -> Optional[Path]:
    candidates = [
        p for p in DOWNLOADS_DIR.glob("XiaomiVNFixer*.apk")
        if p.is_file()
    ]
    if not candidates:
        return None
    return max(candidates, key=lambda p: p.stat().st_mtime)


def read_apk_metadata() -> Optional[dict]:
    global _cache_key, _cached_meta
    apk_path = find_latest_apk()
    if apk_path is None:
        return None
    st = apk_path.stat()
    notes_mtime = NOTES_PATH.stat().st_mtime if NOTES_PATH.is_file() else 0.0
    key = (apk_path.name, st.st_mtime, st.st_size, notes_mtime)
    if key == _cache_key and _cached_meta is not None:
        return _cached_meta

    proc = subprocess.run(
        [str(AAPT2_PATH), "dump", "badging", str(apk_path)],
        capture_output=True,
        text=True,
        timeout=10,
        check=False,
    )
    if proc.returncode != 0:
        return None
    m_code = VERSION_CODE_RE.search(proc.stdout)
    m_name = VERSION_NAME_RE.search(proc.stdout)
    if not m_code or not m_name:
        return None

    h = hashlib.sha256()
    with apk_path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)

    notes = NOTES_PATH.read_text(encoding="utf-8").strip() if NOTES_PATH.is_file() else ""
    meta = {
        "versionCode": int(m_code.group(1)),
        "versionName": m_name.group(1),
        "apkUrl": f"/{apk_path.name}",
        "sizeBytes": st.st_size,
        "sha256": h.hexdigest(),
        "notes": notes,
    }
    _cache_key = key
    _cached_meta = meta
    return meta


class ThreadingHTTPServer(ThreadingMixIn, HTTPServer):
    allow_reuse_address = True
    daemon_threads = True


class UpdateHandler(BaseHTTPRequestHandler):
    def log_message(self, format: str, *args) -> None:
        sys.stdout.write(f"[OTA] {self.address_string()} - {format % args}\n")
        sys.stdout.flush()

    def do_GET(self) -> None:
        path = self.path.split("?", 1)[0]
        if path == "/" or path == "/index.html":
            meta = read_apk_metadata()
            if not meta:
                self.send_error(404, "APK not found")
                return
            ver = html.escape(str(meta["versionName"]))
            code = int(meta["versionCode"])
            size_mb = meta["sizeBytes"] / (1024 * 1024)
            apk_url = html.escape(str(meta["apkUrl"]))
            notes = html.escape(str(meta.get("notes", "")))
            page = (
                "<!doctype html><html lang='vi'><head><meta charset='utf-8'>"
                "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                f"<title>Xiaomi VN Fixer v{ver}</title>"
                "<style>body{font-family:-apple-system,system-ui,sans-serif;max-width:480px;margin:32px auto;padding:0 16px;color:#111}"
                ".card{border:1px solid #ddd;border-radius:14px;padding:20px;background:#fafafa}"
                "a.btn{display:block;text-align:center;background:#1a73e8;color:#fff;text-decoration:none;"
                "padding:14px 18px;border-radius:10px;font-weight:600;margin:16px 0}"
                ".meta{color:#555;font-size:14px;line-height:1.5}</style></head><body>"
                "<div class='card'>"
                f"<h2>Xiaomi VN Fixer v{ver}</h2>"
                f"<p class='meta'>Build code: {code} • Dung lượng: {size_mb:.1f} MB</p>"
                f"<p class='meta'>{notes}</p>"
                f"<a class='btn' href='{apk_url}'>Tải &amp; Cài đè XiaomiVNFixer v{ver}</a>"
                "<p class='meta'>Cài đè trực tiếp, không cần xóa app cũ và không mất ghép nối ADB.</p>"
                "</div></body></html>"
            ).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(page)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(page)
            return

        if path == "/version.json":
            meta = read_apk_metadata()
            if not meta:
                self.send_error(404, "APK not found")
                return
            payload = json.dumps(meta, ensure_ascii=False).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(payload)
            return

        if path == "/XiaomiVNFixer.apk" or (path.startswith("/XiaomiVNFixer") and path.endswith(".apk")):
            apk_path = find_latest_apk()
            if apk_path is None:
                self.send_error(404, "APK not found")
                return
            size = apk_path.stat().st_size
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.android.package-archive")
            self.send_header("Content-Disposition", f'attachment; filename="{apk_path.name}"')
            self.send_header("Content-Length", str(size))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            with apk_path.open("rb") as f:
                for chunk in iter(lambda: f.read(65536), b""):
                    self.wfile.write(chunk)
            return

        self.send_error(404, "Not found")


def start_mdns_advertisement(port: int) -> Optional[subprocess.Popen]:
    """Advertise the LAN OTA server via macOS Bonjour so phones auto-heal DHCP IP changes."""
    try:
        proc = subprocess.Popen(
            ["dns-sd", "-R", "XiaomiVNFixerOTA", "_xiaomivn-ota._tcp", "local", str(port)],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        atexit.register(lambda: proc.terminate() if proc.poll() is None else None)
        return proc
    except FileNotFoundError:
        return None


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "--export-json":
        meta = read_apk_metadata()
        if not meta:
            sys.exit("No XiaomiVNFixer*.apk found in ~/Downloads")
        out_path = Path(sys.argv[2]).expanduser()
        out_path.write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"Exported {out_path} (v{meta['versionName']}, code {meta['versionCode']})")
        sys.exit(0)
    start_mdns_advertisement(PORT)
    server = ThreadingHTTPServer(("0.0.0.0", PORT), UpdateHandler)
    print(f"OTA server listening on http://0.0.0.0:{PORT} (mDNS _xiaomivn-ota._tcp, watching {DOWNLOADS_DIR}/XiaomiVNFixer*.apk)", flush=True)
    server.serve_forever()
