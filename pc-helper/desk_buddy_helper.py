#!/usr/bin/env python3
"""
Desk Buddy PC helper.

Runs a tiny server on your computer so the Desk Buddy app on your phone can
press keys (play/pause, mute, shortcuts), open apps and open websites.

Setup:
    pip install pynput
    python desk_buddy_helper.py

Edit desk_buddy_buttons.json (created on first run) to change the buttons,
then tap "Reload" in the app.
"""

import json
import os
import platform
import secrets
import socket
import subprocess
import sys
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

try:
    from pynput.keyboard import Controller, Key
except ImportError:
    print("This helper needs the 'pynput' package. Install it with:\n\n    python -m pip install pynput\n")
    sys.exit(1)

PORT = 8765
# Windows sometimes reserves port ranges (Hyper-V, WSL, Docker); these are tried in order.
FALLBACK_PORTS = [8765, 5123, 9321, 18765, 28765, 47123]
CONFIG = Path(__file__).resolve().parent / "desk_buddy_buttons.json"
SYSTEM = platform.system()  # "Windows", "Darwin" (Mac) or "Linux"
kb = Controller()


def default_buttons():
    buttons = [
        {"label": "Play / Pause", "keys": "media_play_pause"},
        {"label": "Previous", "keys": "media_previous"},
        {"label": "Next", "keys": "media_next"},
        {"label": "Mute", "keys": "media_volume_mute"},
        {"label": "Volume down", "keys": "media_volume_down"},
        {"label": "Volume up", "keys": "media_volume_up"},
    ]
    if SYSTEM == "Darwin":
        buttons += [
            {"label": "Mission Control", "keys": "ctrl+up"},
            {"label": "Spotlight", "keys": "cmd+space"},
            {"label": "Screenshot", "keys": "cmd+shift+4"},
            {"label": "Lock Mac", "keys": "ctrl+cmd+q"},
            {"label": "Calculator", "open": "Calculator"},
            {"label": "YouTube", "url": "https://www.youtube.com"},
        ]
    else:
        buttons += [
            {"label": "Show desktop", "keys": "win+d"},
            {"label": "Task view", "keys": "win+tab"},
            {"label": "Screenshot", "keys": "win+shift+s"},
            {"label": "Lock PC", "keys": "win+l"},
            {"label": "Calculator", "open": "calc"},
            {"label": "YouTube", "url": "https://www.youtube.com"},
        ]
    return buttons


def load_config():
    if CONFIG.exists():
        with open(CONFIG, encoding="utf-8") as f:
            cfg = json.load(f)
    else:
        cfg = {}
    changed = False
    if not cfg.get("pair_code"):
        cfg["pair_code"] = f"{secrets.randbelow(1_000_000):06d}"
        changed = True
    if "buttons" not in cfg:
        cfg["buttons"] = default_buttons()
        changed = True
    if changed:
        with open(CONFIG, "w", encoding="utf-8") as f:
            json.dump(cfg, f, indent=2)
    return cfg


ALIASES = {
    "win": "cmd", "windows": "cmd", "super": "cmd", "command": "cmd",
    "control": "ctrl", "option": "alt", "return": "enter", "escape": "esc",
    "del": "delete", "pgup": "page_up", "pgdn": "page_down",
}


def to_key(name):
    name = ALIASES.get(name, name)
    if len(name) == 1:
        return name
    if hasattr(Key, name):
        return getattr(Key, name)
    raise ValueError(f"Unknown key '{name}'")


def press_combo(combo):
    keys = [to_key(p.strip().lower()) for p in combo.split("+") if p.strip()]
    if not keys:
        return
    for k in keys[:-1]:
        kb.press(k)
    kb.press(keys[-1])
    kb.release(keys[-1])
    for k in reversed(keys[:-1]):
        kb.release(k)


def open_app(name):
    if SYSTEM == "Windows":
        os.startfile(name)  # works for "calc", "notepad", paths, etc.
    elif SYSTEM == "Darwin":
        subprocess.Popen(["open", "-a", name])
    else:
        subprocess.Popen([name])


def run_button(b):
    if "keys" in b:
        press_combo(b["keys"])
    elif "open" in b:
        open_app(b["open"])
    elif "url" in b:
        webbrowser.open(b["url"])
    elif "run" in b:
        subprocess.Popen(b["run"], shell=True)
    else:
        raise ValueError("Button needs one of: keys, open, url, run")


class Handler(BaseHTTPRequestHandler):
    def _send(self, code, obj):
        body = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self, cfg):
        given = self.headers.get("X-Pair-Code", "")
        if not secrets.compare_digest(given, cfg["pair_code"]):
            self._send(401, {"error": "wrong pairing code"})
            return False
        return True

    def do_GET(self):
        if self.path != "/buttons":
            return self._send(404, {"error": "not found"})
        cfg = load_config()  # re-read so edits apply on "Reload"
        if not self._authorized(cfg):
            return
        self._send(200, {"buttons": [
            {"id": str(i), "label": b.get("label", "?")} for i, b in enumerate(cfg["buttons"])
        ]})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length:
            self.rfile.read(length)
        if not self.path.startswith("/press/"):
            return self._send(404, {"error": "not found"})
        cfg = load_config()
        if not self._authorized(cfg):
            return
        try:
            b = cfg["buttons"][int(self.path.rsplit("/", 1)[-1])]
            run_button(b)
            print(f"Pressed: {b.get('label')}")
            self._send(200, {"ok": True})
        except Exception as e:  # report problems to the phone instead of crashing
            print(f"Button failed: {e}")
            self._send(500, {"error": str(e)})

    def log_message(self, *args):
        pass


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))  # no data is sent; just picks the right network card
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


def all_ips():
    ips = set()
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ips.add(info[4][0])
    except OSError:
        pass
    ips.add(lan_ip())
    ips.discard("127.0.0.1")
    # Home Wi-Fi addresses first; 172.x is usually a virtual adapter (WSL/Hyper-V)
    return sorted(ips, key=lambda ip: (not ip.startswith("192.168."), ip.startswith("172."), ip))


def main():
    cfg = load_config()
    server = None
    for port in FALLBACK_PORTS:
        try:
            server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
            break
        except OSError:
            print(f"Port {port} is blocked or busy on this PC, trying another...")
    if server is None:
        print("Couldn't open any port. Restart the PC and try again.")
        input("Press Enter to close.")
        return
    port = server.server_address[1]
    print("Desk Buddy helper is running.\n")
    print("In the app, tap the gear and enter:")
    ips = all_ips() or ["127.0.0.1"]
    print(f"    PC address:   {ips[0]}:{port}")
    print(f"    Pairing code: {cfg['pair_code']}\n")
    if len(ips) > 1:
        print("    (If that doesn't connect, try: " + ", ".join(f"{ip}:{port}" for ip in ips[1:]) + ")")
    print(f"\nTest it: on the phone, open Chrome and go to http://{ips[0]}:{port}/buttons")
    print("If you see 'wrong pairing code', the connection works.\n")
    print(f"Edit buttons in: {CONFIG}")
    if SYSTEM == "Windows":
        print("If Windows Firewall asks, allow Python on Private networks.")
    if SYSTEM == "Darwin":
        print("On Mac, allow your Terminal in System Settings > Privacy & Security > Accessibility.")
    print("\nLeave this window open. Press Ctrl+C to stop.")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
