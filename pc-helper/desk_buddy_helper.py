#!/usr/bin/env python3
"""
Desk Buddy PC helper (Windows).

Runs a small server on your PC that the Desk Buddy app on your phone talks to:
  - live stats: CPU, RAM, GPU, network, disk, uptime
  - now playing: title, artist, album art, progress, play/pause/next/previous
  - per-app volume mixer (like Windows' Volume Mixer)
  - your custom shortcut buttons

Start it by double-clicking start_helper.bat, or:
    python -m pip install -r requirements.txt
    python desk_buddy_helper.py

Edit desk_buddy_buttons.json (created on first run) to change the buttons,
then tap "Reload" on the app's PC page.
"""

import asyncio
import ctypes
import datetime
import json
import os
import platform
import secrets
import socket
import struct
import subprocess
import sys
import threading
import time
import webbrowser
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlparse

try:
    from pynput.keyboard import Controller, Key
except ImportError:
    print("This helper needs some packages. Install them with:\n\n"
          "    python -m pip install -r requirements.txt\n")
    sys.exit(1)

try:
    import psutil
except ImportError:
    psutil = None

PORT = 8765
# Windows sometimes reserves port ranges (Hyper-V, WSL, Docker); these are tried in order.
FALLBACK_PORTS = [8765, 5123, 9321, 18765, 28765, 47123]
CONFIG = Path(__file__).resolve().parent / "desk_buddy_buttons.json"
SYSTEM = platform.system()  # "Windows", "Darwin" (Mac) or "Linux"
IS_WIN = SYSTEM == "Windows"
kb = Controller()
STARTED = time.time()


def log(msg):
    print(time.strftime("%H:%M:%S"), msg, flush=True)


# --------------------------------------------------------------------------- buttons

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
    if IS_WIN:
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


# --------------------------------------------------------------------------- PNG + icons

def encode_png(w, h, rgba):
    raw = b"".join(b"\x00" + rgba[y * w * 4:(y + 1) * w * 4] for y in range(h))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw))
            + chunk(b"IEND", b""))


def bgra_to_rgba(buf):
    out = bytearray(len(buf))
    out[0::4] = buf[2::4]
    out[1::4] = buf[1::4]
    out[2::4] = buf[0::4]
    out[3::4] = buf[3::4]
    if not any(out[3::4]):  # icon without an alpha channel: make it opaque
        out[3::4] = b"\xff" * (len(buf) // 4)
    return bytes(out)


def exe_icon_png(path, size=48):
    """Extract an app's icon from its .exe as PNG bytes (Windows only)."""
    if not IS_WIN or not path:
        return None
    from ctypes import wintypes
    shell32, user32, gdi32 = ctypes.windll.shell32, ctypes.windll.user32, ctypes.windll.gdi32
    HANDLE = ctypes.c_void_p
    shell32.ExtractIconExW.argtypes = [wintypes.LPCWSTR, ctypes.c_int, ctypes.POINTER(HANDLE),
                                       ctypes.POINTER(HANDLE), wintypes.UINT]
    shell32.ExtractIconExW.restype = wintypes.UINT
    user32.GetDC.argtypes = [HANDLE]; user32.GetDC.restype = HANDLE
    user32.ReleaseDC.argtypes = [HANDLE, HANDLE]
    user32.DrawIconEx.argtypes = [HANDLE, ctypes.c_int, ctypes.c_int, HANDLE, ctypes.c_int,
                                  ctypes.c_int, wintypes.UINT, HANDLE, wintypes.UINT]
    user32.DestroyIcon.argtypes = [HANDLE]
    gdi32.CreateCompatibleDC.argtypes = [HANDLE]; gdi32.CreateCompatibleDC.restype = HANDLE
    gdi32.CreateDIBSection.argtypes = [HANDLE, ctypes.c_void_p, wintypes.UINT,
                                       ctypes.POINTER(ctypes.c_void_p), HANDLE, wintypes.DWORD]
    gdi32.CreateDIBSection.restype = HANDLE
    gdi32.SelectObject.argtypes = [HANDLE, HANDLE]; gdi32.SelectObject.restype = HANDLE
    gdi32.DeleteObject.argtypes = [HANDLE]
    gdi32.DeleteDC.argtypes = [HANDLE]

    large = HANDLE()
    if shell32.ExtractIconExW(path, 0, ctypes.byref(large), None, 1) == 0 or not large.value:
        return None

    class BITMAPINFOHEADER(ctypes.Structure):
        _fields_ = [("biSize", wintypes.DWORD), ("biWidth", wintypes.LONG), ("biHeight", wintypes.LONG),
                    ("biPlanes", wintypes.WORD), ("biBitCount", wintypes.WORD),
                    ("biCompression", wintypes.DWORD), ("biSizeImage", wintypes.DWORD),
                    ("biXPelsPerMeter", wintypes.LONG), ("biYPelsPerMeter", wintypes.LONG),
                    ("biClrUsed", wintypes.DWORD), ("biClrImportant", wintypes.DWORD)]

    bmi = BITMAPINFOHEADER()
    bmi.biSize = ctypes.sizeof(BITMAPINFOHEADER)
    bmi.biWidth, bmi.biHeight = size, -size  # top-down
    bmi.biPlanes, bmi.biBitCount = 1, 32
    screen = user32.GetDC(None)
    memdc = gdi32.CreateCompatibleDC(screen)
    bits = ctypes.c_void_p()
    bmp = gdi32.CreateDIBSection(memdc, ctypes.byref(bmi), 0, ctypes.byref(bits), None, 0)
    try:
        old = gdi32.SelectObject(memdc, bmp)
        user32.DrawIconEx(memdc, 0, 0, large, size, size, 0, None, 3)  # DI_NORMAL
        data = ctypes.string_at(bits, size * size * 4)
        gdi32.SelectObject(memdc, old)
        return encode_png(size, size, bgra_to_rgba(data))
    finally:
        gdi32.DeleteObject(bmp)
        gdi32.DeleteDC(memdc)
        user32.ReleaseDC(None, screen)
        user32.DestroyIcon(large)


# --------------------------------------------------------------------------- stats

class Stats:
    def __init__(self):
        self.lock = threading.Lock()
        self.data = None
        self.gpu = None
        self.gpu_name = ""
        self._nvml = None

    def start(self):
        if psutil is None:
            log("Stats off: install psutil")
            return
        self._init_gpu()
        threading.Thread(target=self._loop, daemon=True).start()
        if self._nvml is None and IS_WIN:
            threading.Thread(target=self._windows_gpu_loop, daemon=True).start()

    def _init_gpu(self):
        try:
            import pynvml
            pynvml.nvmlInit()
            h = pynvml.nvmlDeviceGetHandleByIndex(0)
            name = pynvml.nvmlDeviceGetName(h)
            self.gpu_name = name.decode() if isinstance(name, bytes) else str(name)
            self._nvml = (pynvml, h)
            log(f"GPU: {self.gpu_name} (NVIDIA)")
        except Exception:
            self._nvml = None
            if IS_WIN:
                try:
                    out = subprocess.run(
                        ["powershell", "-NoProfile", "-Command",
                         "(Get-CimInstance Win32_VideoController | Select-Object -First 1).Name"],
                        capture_output=True, text=True, timeout=15,
                        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
                    self.gpu_name = out.stdout.strip()
                    log(f"GPU: {self.gpu_name}")
                except Exception:
                    pass

    def _nvidia(self):
        pynvml, h = self._nvml
        util = pynvml.nvmlDeviceGetUtilizationRates(h).gpu
        mem = pynvml.nvmlDeviceGetMemoryInfo(h)
        try:
            temp = pynvml.nvmlDeviceGetTemperature(h, pynvml.NVML_TEMPERATURE_GPU)
        except Exception:
            temp = None
        return {"load": float(util), "temp": temp, "vramUsed": mem.used / 2**30,
                "vramTotal": mem.total / 2**30, "name": self.gpu_name}

    def _typeperf(self, counter):
        out = subprocess.run(["typeperf", counter, "-sc", "1"], capture_output=True, text=True,
                             timeout=10, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        lines = [l for l in out.stdout.splitlines() if l.startswith('"')]
        if len(lines) < 2:
            return None
        vals = []
        for v in lines[1].split('","')[1:]:
            try:
                vals.append(float(v.strip('"')))
            except ValueError:
                pass
        return vals

    def _windows_gpu_loop(self):
        """AMD / Intel: read Windows performance counters (no temperature available)."""
        while True:
            try:
                load = self._typeperf(r"\GPU Engine(*engtype_3D)\Utilization Percentage")
                mem = self._typeperf(r"\GPU Adapter Memory(*)\Dedicated Usage")
                g = {"load": min(100.0, sum(load)) if load else None, "temp": None,
                     "vramUsed": max(mem) / 2**30 if mem else None, "vramTotal": None,
                     "name": self.gpu_name}
                with self.lock:
                    self.gpu = g
            except Exception:
                pass
            time.sleep(2)

    def _loop(self):
        psutil.cpu_percent(None)
        last = psutil.net_io_counters()
        last_t = time.time()
        disk_path = "C:\\" if IS_WIN else "/"
        while True:
            time.sleep(1)
            try:
                now = time.time()
                net = psutil.net_io_counters()
                dt = max(0.001, now - last_t)
                down = (net.bytes_recv - last.bytes_recv) / dt
                up = (net.bytes_sent - last.bytes_sent) / dt
                last, last_t = net, now
                vm = psutil.virtual_memory()
                disk = psutil.disk_usage(disk_path)
                gpu = None
                if self._nvml:
                    try:
                        gpu = self._nvidia()
                    except Exception:
                        gpu = None
                else:
                    with self.lock:
                        gpu = self.gpu
                d = {
                    "cpu": psutil.cpu_percent(None),
                    "ram": vm.percent, "ramUsed": vm.used / 2**30, "ramTotal": vm.total / 2**30,
                    "netDown": down, "netUp": up,
                    "disk": disk.percent, "diskUsed": disk.used / 2**30, "diskTotal": disk.total / 2**30,
                    "uptime": int(now - psutil.boot_time()),
                    "gpu": gpu,
                }
                with self.lock:
                    self.data = d
            except Exception as e:
                log(f"Stats error: {e}")

    def snapshot(self):
        with self.lock:
            return self.data


# --------------------------------------------------------------------------- audio mixer

class Mixer:
    """Master + per-app volumes through Windows' audio APIs (pycaw). All COM calls run on one thread."""

    def __init__(self):
        self.lock = threading.Lock()
        self.master = None  # {"vol": 0..1, "mute": bool}
        self.apps = []
        self.icons = {}
        self._exe = {}
        self._seen = {}  # app id -> last time it was making sound
        self._cmds = []
        self._wake = threading.Event()
        self.ok = False

    def start(self):
        if not IS_WIN:
            return
        threading.Thread(target=self._loop, daemon=True).start()

    def command(self, target, vol=None, mute=None, delta=None):
        with self.lock:
            self._cmds.append((target, vol, mute, delta))
        self._wake.set()

    def _endpoint(self, AudioUtilities, IAudioEndpointVolume):
        dev = AudioUtilities.GetSpeakers()
        ep = getattr(dev, "EndpointVolume", None)
        if ep is None:
            from ctypes import POINTER, cast
            from comtypes import CLSCTX_ALL
            iface = dev.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None)
            ep = cast(iface, POINTER(IAudioEndpointVolume))
        return ep

    def _loop(self):
        try:
            import comtypes
            from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume
            comtypes.CoInitialize()
        except Exception as e:
            log(f"Mixer off ({e}). Install pycaw: python -m pip install -r requirements.txt")
            return
        self.ok = True
        ep = None
        while True:
            try:
                if ep is None:
                    ep = self._endpoint(AudioUtilities, IAudioEndpointVolume)
                sessions = AudioUtilities.GetAllSessions()
                with self.lock:
                    cmds, self._cmds = self._cmds, []
                for target, vol, mute, delta in cmds:
                    self._apply(ep, sessions, target, vol, mute, delta)
                self._read(ep, sessions)
            except Exception as e:
                log(f"Mixer error: {e}")
                ep = None  # default speakers may have changed
            self._wake.wait(0.5)
            self._wake.clear()

    @staticmethod
    def _app_id(s):
        p = s.Process
        return p.name().lower() if p else None

    def _apply(self, ep, sessions, target, vol, mute, delta):
        if target == "master":
            cur = ep.GetMasterVolumeLevelScalar()
            if delta is not None:
                vol = cur + delta
            if vol is not None:
                ep.SetMasterVolumeLevelScalar(max(0.0, min(1.0, vol)), None)
            if mute is not None:
                ep.SetMute(int(not ep.GetMute()) if mute == "toggle" else int(bool(mute)), None)
            return
        for s in sessions:
            if self._app_id(s) != target:
                continue
            sv = s.SimpleAudioVolume
            new = vol
            if delta is not None:
                new = sv.GetMasterVolume() + delta
            if new is not None:
                sv.SetMasterVolume(max(0.0, min(1.0, new)), None)
            if mute is not None:
                sv.SetMute(int(not sv.GetMute()) if mute == "toggle" else int(bool(mute)), None)

    def _read(self, ep, sessions):
        now = time.time()
        apps = {}
        for s in sessions:
            aid = self._app_id(s)
            if not aid:
                continue
            try:
                active = s.State == 1
            except Exception:
                active = True
            if active:
                self._seen[aid] = now
            # keep an app for 20 s after it stops making sound, so channels don't flicker
            if now - self._seen.get(aid, 0) > 20:
                continue
            sv = s.SimpleAudioVolume
            if aid not in apps:
                name = aid[:-4] if aid.endswith(".exe") else aid
                apps[aid] = {"id": aid, "name": name.replace("_", " ").title(),
                             "vol": sv.GetMasterVolume(), "mute": bool(sv.GetMute()),
                             "icon": False}
                if aid not in self._exe:
                    try:
                        self._exe[aid] = s.Process.exe()
                    except Exception:
                        self._exe[aid] = None
        for aid in apps:
            if aid not in self.icons:
                try:
                    self.icons[aid] = exe_icon_png(self._exe.get(aid))
                except Exception:
                    self.icons[aid] = None
            apps[aid]["icon"] = self.icons.get(aid) is not None
        master = {"vol": ep.GetMasterVolumeLevelScalar(), "mute": bool(ep.GetMute())}
        with self.lock:
            self.master = master
            self.apps = sorted(apps.values(), key=lambda a: a["name"])

    def snapshot(self):
        with self.lock:
            return self.master, list(self.apps)


# --------------------------------------------------------------------------- now playing

class Media:
    """Now playing through Windows' media controls (works with Spotify, browsers, etc.)."""

    def __init__(self):
        self.lock = threading.Lock()
        self.info = None
        self.art = None
        self.art_id = ""
        self.loop = None
        self.ok = False

    def start(self):
        if not IS_WIN:
            return
        threading.Thread(target=self._thread, daemon=True).start()

    def _thread(self):
        try:
            from winrt.windows.media.control import \
                GlobalSystemMediaTransportControlsSessionManager as Manager
        except Exception as e:
            log(f"Now playing off ({e}). Install it: python -m pip install -r requirements.txt")
            return
        self.ok = True
        self.loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self.loop)
        self.loop.run_until_complete(self._run(Manager))

    async def _run(self, Manager):
        mgr = None
        while True:
            try:
                if mgr is None:
                    mgr = await Manager.request_async()
                await self._refresh(mgr)
            except Exception as e:
                log(f"Now playing error: {e}")
                mgr = None
            await asyncio.sleep(1)

    async def _refresh(self, mgr):
        s = mgr.get_current_session()
        if s is None:
            with self.lock:
                self.info = None
            return
        props = await s.try_get_media_properties_async()
        playback = s.get_playback_info()
        tl = s.get_timeline_properties()
        playing = int(playback.playback_status) == 4  # PLAYING
        pos = tl.position.total_seconds()
        dur = (tl.end_time - tl.start_time).total_seconds()
        if playing:
            try:
                upd = tl.last_updated_time
                pos += (datetime.datetime.now(datetime.timezone.utc) - upd).total_seconds()
            except Exception:
                pass
        title, artist = props.title or "", props.artist or ""
        art_id = f"{title}|{artist}"
        if art_id != self.art_id:
            art = None
            try:
                art = await self._read_thumb(props.thumbnail)
            except Exception:
                art = None
            with self.lock:
                self.art, self.art_id = art, art_id
        with self.lock:
            self.info = {"title": title, "artist": artist, "playing": playing,
                         "pos": max(0.0, min(pos, dur)) if dur > 0 else 0.0, "dur": max(0.0, dur),
                         "artId": str(zlib.crc32(art_id.encode())) if self.art else ""}

    @staticmethod
    async def _read_thumb(ref):
        if ref is None:
            return None
        from winrt.windows.storage.streams import Buffer, DataReader, InputStreamOptions
        stream = await ref.open_read_async()
        size = int(stream.size)
        if size <= 0:
            return None
        buf = Buffer(size)
        buf = await stream.read_async(buf, size, InputStreamOptions.READ_AHEAD)
        try:
            return bytes(buf)
        except Exception:
            reader = DataReader.from_buffer(buf)
            data = bytearray(buf.length)
            reader.read_bytes(data)
            return bytes(data)

    def snapshot(self):
        with self.lock:
            return self.info, self.art

    def control(self, action):
        """play/pause, next, previous through Windows; falls back to media keys."""
        keys = {"playpause": "media_play_pause", "next": "media_next", "prev": "media_previous"}
        if self.loop is None:
            press_combo(keys[action])
            return

        async def go():
            from winrt.windows.media.control import \
                GlobalSystemMediaTransportControlsSessionManager as Manager
            s = (await Manager.request_async()).get_current_session()
            if s is None:
                return False
            if action == "playpause":
                return await s.try_toggle_play_pause_async()
            if action == "next":
                return await s.try_skip_next_async()
            return await s.try_skip_previous_async()

        try:
            ok = asyncio.run_coroutine_threadsafe(go(), self.loop).result(timeout=3)
        except Exception:
            ok = False
        if not ok:
            press_combo(keys[action])


STATS, MIXER, MEDIA = Stats(), Mixer(), Media()


def state_json():
    master, apps = MIXER.snapshot()
    info, _ = MEDIA.snapshot()
    return {"stats": STATS.snapshot(), "media": info, "master": master, "apps": apps,
            "features": {"stats": psutil is not None, "mixer": MIXER.ok, "media": MEDIA.ok}}


# --------------------------------------------------------------------------- HTTP server

class Handler(BaseHTTPRequestHandler):
    def _send(self, code, obj=None, body=None, ctype="application/json"):
        if body is None:
            body = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self, cfg):
        given = self.headers.get("X-Pair-Code", "")
        if not secrets.compare_digest(given, cfg["pair_code"]):
            self._send(401, {"error": "wrong pairing code"})
            return False
        return True

    def do_GET(self):
        url = urlparse(self.path)
        cfg = load_config()
        if not self._authorized(cfg):
            return
        if url.path == "/buttons":
            self._send(200, {"buttons": [
                {"id": str(i), "label": b.get("label", "?")} for i, b in enumerate(cfg["buttons"])
            ]})
        elif url.path == "/state":
            self._send(200, state_json())
        elif url.path == "/art":
            _, art = MEDIA.snapshot()
            if art:
                self._send(200, body=art, ctype="image/jpeg")
            else:
                self._send(404, {"error": "no art"})
        elif url.path.startswith("/icon/"):
            icon = MIXER.icons.get(unquote(url.path[len("/icon/"):]))
            if icon:
                self._send(200, body=icon, ctype="image/png")
            else:
                self._send(404, {"error": "no icon"})
        else:
            self._send(404, {"error": "not found"})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length:
            self.rfile.read(length)
        url = urlparse(self.path)
        cfg = load_config()
        if not self._authorized(cfg):
            return
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        try:
            if url.path.startswith("/press/"):
                b = cfg["buttons"][int(url.path.rsplit("/", 1)[-1])]
                run_button(b)
                log(f"Pressed: {b.get('label')}")
            elif url.path.startswith("/action/"):
                action = url.path.rsplit("/", 1)[-1]
                if action in ("playpause", "next", "prev"):
                    MEDIA.control(action)
                elif action in ("volup", "voldown"):
                    if MIXER.ok:
                        MIXER.command("master", delta=0.02 if action == "volup" else -0.02)
                    else:
                        press_combo("media_volume_up" if action == "volup" else "media_volume_down")
                else:
                    return self._send(404, {"error": "unknown action"})
            elif url.path == "/mixer":
                target = q.get("id", "master")
                vol = float(q["vol"]) if "vol" in q else None
                delta = float(q["delta"]) if "delta" in q else None
                mute = q.get("mute")
                if mute not in (None, "toggle"):
                    mute = mute in ("1", "true")
                MIXER.command(target, vol=vol, mute=mute, delta=delta)
            else:
                return self._send(404, {"error": "not found"})
            self._send(200, {"ok": True})
        except Exception as e:  # report problems to the phone instead of crashing
            log(f"Request failed: {e}")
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
    STATS.start()
    MIXER.start()
    MEDIA.start()

    ips = all_ips() or ["127.0.0.1"]
    print("Desk Buddy helper is running.\n")
    print("In the app, tap the gear and enter:")
    print(f"    PC address:   {ips[0]}:{port}")
    print(f"    Pairing code: {cfg['pair_code']}\n")
    if len(ips) > 1:
        print("    (If that doesn't connect, try: " + ", ".join(f"{ip}:{port}" for ip in ips[1:]) + ")")
    print(f"\nTest it: on the phone, open Chrome and go to http://{ips[0]}:{port}/buttons")
    print("If you see 'wrong pairing code', the connection works.\n")
    print(f"Edit buttons in: {CONFIG}")
    if IS_WIN:
        print("If Windows Firewall asks, allow Python on Private networks.")
    if SYSTEM == "Darwin":
        print("On Mac, allow your Terminal in System Settings > Privacy & Security > Accessibility.")
    print("\nLeave this window open. Press Ctrl+C to stop.\n", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
