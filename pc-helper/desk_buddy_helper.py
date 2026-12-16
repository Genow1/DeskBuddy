#!/usr/bin/env python3
"""
Desk Buddy PC helper (Windows).

Runs a small server on your PC that the Desk Buddy app on your phone talks to:
  - live stats: CPU, RAM, GPU, network, disk, uptime
  - now playing: title, artist, album art, progress, play/pause/next/previous
  - per-app volume mixer (like Windows' Volume Mixer)
  - your custom shortcut buttons

Run DeskBuddyHelper.exe (no Python needed): it runs in the background, starts with Windows,
and can be closed from Task Manager. Or with Python: double-click start_helper.bat.

Options: --no-autostart (don't start with Windows), --remove-autostart, --selftest

Edit desk_buddy_buttons.json (created on first run) to change the buttons,
then tap "Reload" on the app's PC page.
"""

import argparse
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
SYSTEM = platform.system()  # "Windows", "Darwin" (Mac) or "Linux"
IS_WIN = SYSTEM == "Windows"
FROZEN = getattr(sys, "frozen", False)  # running as DeskBuddyHelper.exe
if FROZEN and IS_WIN:
    APP_DIR = Path(os.environ.get("LOCALAPPDATA", Path.home())) / "DeskBuddy"
else:
    APP_DIR = Path(__file__).resolve().parent
APP_DIR.mkdir(parents=True, exist_ok=True)
CONFIG = APP_DIR / "desk_buddy_buttons.json"
LOG_FILE = APP_DIR / "desk_buddy_helper.log"
INFO_FILE = APP_DIR / "Desk Buddy connection.txt"
APP_NAME = "Desk Buddy helper"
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


# --------------------------------------------------------------------------- second monitor

VIRTUAL_HINTS = ("virtual", "idd", "vdd", "mtt", "parsec", "spacedesk", "usbmmidd", "amyuni", "linuxfoundation", "sunshine")


def set_dpi_aware():
    """Use real pixel coordinates on high-DPI screens (needed for capture and clicks to line up)."""
    if not IS_WIN:
        return
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)  # per-monitor aware
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass


def list_monitors():
    """Monitors attached to the desktop: name, position, size, and whether it looks virtual."""
    if not IS_WIN:
        return []
    from ctypes import wintypes

    class DISPLAY_DEVICEW(ctypes.Structure):
        _fields_ = [("cb", wintypes.DWORD), ("DeviceName", ctypes.c_wchar * 32),
                    ("DeviceString", ctypes.c_wchar * 128), ("StateFlags", wintypes.DWORD),
                    ("DeviceID", ctypes.c_wchar * 128), ("DeviceKey", ctypes.c_wchar * 128)]

    class DEVMODEW(ctypes.Structure):
        _fields_ = [("dmDeviceName", ctypes.c_wchar * 32), ("dmSpecVersion", wintypes.WORD),
                    ("dmDriverVersion", wintypes.WORD), ("dmSize", wintypes.WORD),
                    ("dmDriverExtra", wintypes.WORD), ("dmFields", wintypes.DWORD),
                    ("dmPositionX", wintypes.LONG), ("dmPositionY", wintypes.LONG),
                    ("dmDisplayOrientation", wintypes.DWORD), ("dmDisplayFixedOutput", wintypes.DWORD),
                    ("dmColor", ctypes.c_short), ("dmDuplex", ctypes.c_short),
                    ("dmYResolution", ctypes.c_short), ("dmTTOption", ctypes.c_short),
                    ("dmCollate", ctypes.c_short), ("dmFormName", ctypes.c_wchar * 32),
                    ("dmLogPixels", wintypes.WORD), ("dmBitsPerPel", wintypes.DWORD),
                    ("dmPelsWidth", wintypes.DWORD), ("dmPelsHeight", wintypes.DWORD),
                    ("dmDisplayFlags", wintypes.DWORD), ("dmDisplayFrequency", wintypes.DWORD),
                    ("dmICMMethod", wintypes.DWORD), ("dmICMIntent", wintypes.DWORD),
                    ("dmMediaType", wintypes.DWORD), ("dmDitherType", wintypes.DWORD),
                    ("dmReserved1", wintypes.DWORD), ("dmReserved2", wintypes.DWORD),
                    ("dmPanningWidth", wintypes.DWORD), ("dmPanningHeight", wintypes.DWORD)]

    user32 = ctypes.windll.user32
    out = []
    i = 0
    while True:
        dd = DISPLAY_DEVICEW()
        dd.cb = ctypes.sizeof(dd)
        if not user32.EnumDisplayDevicesW(None, i, ctypes.byref(dd), 0):
            break
        i += 1
        if not dd.StateFlags & 0x1:  # DISPLAY_DEVICE_ATTACHED_TO_DESKTOP
            continue
        dm = DEVMODEW()
        dm.dmSize = ctypes.sizeof(dm)
        if not user32.EnumDisplaySettingsExW(dd.DeviceName, -1, ctypes.byref(dm), 0):
            continue
        mon = DISPLAY_DEVICEW()
        mon.cb = ctypes.sizeof(mon)
        mon_name = ""
        mon_id = ""
        if user32.EnumDisplayDevicesW(dd.DeviceName, 0, ctypes.byref(mon), 0):
            mon_name, mon_id = mon.DeviceString, mon.DeviceID
        text = " ".join([dd.DeviceString, dd.DeviceID, mon_name, mon_id]).lower()
        out.append({
            "index": len(out), "device": dd.DeviceName, "name": dd.DeviceString or mon_name or dd.DeviceName,
            "x": dm.dmPositionX, "y": dm.dmPositionY, "w": dm.dmPelsWidth, "h": dm.dmPelsHeight,
            "primary": bool(dd.StateFlags & 0x4), "virtual": any(h in text for h in VIRTUAL_HINTS),
        })
    return out


class Screen:
    """Streams one monitor to the phone as JPEG frames and turns touches into mouse input."""

    def __init__(self):
        self.ok = False
        self.mouse = None
        self.lock = threading.Lock()
        try:
            import mss  # noqa: F401
            from PIL import Image  # noqa: F401
            self.ok = IS_WIN or bool(os.environ.get("DESKBUDDY_SCREEN_ANY_OS"))
        except Exception as e:
            log(f"Second monitor off ({e}). Install it: python -m pip install -r requirements.txt")

    def info(self):
        mons = list_monitors()
        pick = self.pick(mons, None)
        return {"ok": self.ok, "monitors": mons, "selected": pick["index"] if pick else None,
                "hasVirtual": any(m["virtual"] for m in mons)}

    @staticmethod
    def pick(mons, index):
        if not mons:
            return None
        if index is not None and 0 <= index < len(mons):
            return mons[index]
        for m in mons:
            if m["virtual"]:
                return m
        for m in mons:
            if not m["primary"]:
                return m
        return mons[0]

    def _cursor(self):
        if not IS_WIN:
            return None
        from ctypes import wintypes
        pt = wintypes.POINT()
        if ctypes.windll.user32.GetCursorPos(ctypes.byref(pt)):
            return pt.x, pt.y
        return None

    def stream(self, handler, index, width, quality, fps):
        import io
        import mss
        from PIL import Image, ImageDraw
        mon = self.pick(list_monitors(), index)
        if mon is None:
            handler._send(404, {"error": "no monitor"})
            return
        handler.send_response(200)
        handler.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
        handler.send_header("Cache-Control", "no-store")
        handler.send_header("X-Monitor", f'{mon["index"]};{mon["w"]}x{mon["h"]};{int(mon["virtual"])}')
        handler.send_header("X-Monitor-Name", "".join(ch if 32 <= ord(ch) < 127 else "?" for ch in mon["name"]))
        handler.end_headers()
        log(f'Second monitor: streaming {mon["name"]} ({mon["w"]}x{mon["h"]})')
        area = {"left": mon["x"], "top": mon["y"], "width": mon["w"], "height": mon["h"]}
        frame_time = 1.0 / max(1, min(fps, 40))
        last_crc, last_sent = None, 0.0
        with mss.mss() as sct:
            while True:
                t0 = time.time()
                shot = sct.grab(area)
                cur = self._cursor()
                crc = zlib.crc32(shot.bgra)
                if cur:
                    crc ^= (cur[0] * 73856093) ^ (cur[1] * 19349663)
                if crc != last_crc or t0 - last_sent > 2.0:  # unchanged screen: only a keep-alive every 2 s
                    img = Image.frombytes("RGB", shot.size, shot.bgra, "raw", "BGRX")
                    scale = 1.0
                    if width and width < img.width:
                        scale = width / img.width
                        img = img.resize((width, max(1, int(img.height * scale))), Image.BILINEAR)
                    if cur and area["left"] <= cur[0] < area["left"] + area["width"] \
                            and area["top"] <= cur[1] < area["top"] + area["height"]:
                        cx = (cur[0] - area["left"]) * scale
                        cy = (cur[1] - area["top"]) * scale
                        k = max(1.0, img.width / 900)
                        arrow = [(cx, cy), (cx, cy + 17 * k), (cx + 4.5 * k, cy + 13 * k),
                                 (cx + 8 * k, cy + 20 * k), (cx + 10.5 * k, cy + 19 * k),
                                 (cx + 7 * k, cy + 12 * k), (cx + 12 * k, cy + 12 * k)]
                        ImageDraw.Draw(img).polygon(arrow, fill=(255, 255, 255), outline=(0, 0, 0))
                    buf = io.BytesIO()
                    img.save(buf, "JPEG", quality=quality)
                    data = buf.getvalue()
                    try:
                        handler.wfile.write(b"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                                            + str(len(data)).encode() + b"\r\n\r\n" + data + b"\r\n")
                        handler.wfile.flush()
                    except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, OSError):
                        log("Second monitor: phone disconnected")
                        return
                    last_crc, last_sent = crc, t0
                time.sleep(max(0.0, frame_time - (time.time() - t0)))

    def input(self, index, kind, x, y, dy):
        from pynput.mouse import Button
        from pynput.mouse import Controller as MouseController
        mon = self.pick(list_monitors(), index)
        if mon is None:
            return
        with self.lock:
            if self.mouse is None:
                self.mouse = MouseController()
            m = self.mouse
            px = int(mon["x"] + max(0.0, min(0.9999, x)) * mon["w"])
            py = int(mon["y"] + max(0.0, min(0.9999, y)) * mon["h"])
            m.position = (px, py)
            if kind == "down":
                m.press(Button.left)
            elif kind == "up":
                m.release(Button.left)
            elif kind == "click":
                m.click(Button.left)
            elif kind == "rclick":
                m.click(Button.right)
            elif kind == "scroll":
                m.scroll(0, int(dy))
            # "move" just moves the pointer


STATS, MIXER, MEDIA = Stats(), Mixer(), Media()
SCREEN = None  # created in main(), after DPI awareness is set


def state_json():
    master, apps = MIXER.snapshot()
    info, _ = MEDIA.snapshot()
    return {"stats": STATS.snapshot(), "media": info, "master": master, "apps": apps,
            "features": {"stats": psutil is not None, "mixer": MIXER.ok, "media": MEDIA.ok,
                         "screen": bool(SCREEN and SCREEN.ok)}}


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
        elif url.path == "/screen/info":
            self._send(200, SCREEN.info() if SCREEN else {"ok": False, "monitors": []})
        elif url.path == "/screen/stream":
            q = {k: v[0] for k, v in parse_qs(url.query).items()}
            if not (SCREEN and SCREEN.ok):
                return self._send(503, {"error": "second monitor not available"})
            idx = int(q["monitor"]) if q.get("monitor", "").lstrip("-").isdigit() and int(q["monitor"]) >= 0 else None
            SCREEN.stream(self, idx, int(q.get("w", "1600")), max(30, min(90, int(q.get("q", "70")))),
                          int(q.get("fps", "25")))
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
            elif url.path == "/screen/input":
                if not (SCREEN and SCREEN.ok):
                    return self._send(503, {"error": "second monitor not available"})
                idx = int(q["monitor"]) if q.get("monitor", "").lstrip("-").isdigit() and int(q["monitor"]) >= 0 else None
                SCREEN.input(idx, q.get("t", "move"), float(q.get("x", 0)), float(q.get("y", 0)),
                             float(q.get("dy", 0)))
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


# --------------------------------------------------------------------------- background app (Windows)

_MUTEX = None


def redirect_output():
    """A windowless .exe has no console: send output to a log file instead."""
    if sys.stdout is not None and not FROZEN:
        return
    try:
        if LOG_FILE.exists() and LOG_FILE.stat().st_size > 1_000_000:
            LOG_FILE.unlink()
    except OSError:
        pass
    f = open(LOG_FILE, "a", encoding="utf-8", buffering=1)
    sys.stdout = sys.stderr = f


def already_running():
    """True if another copy of the helper is running (Windows)."""
    global _MUTEX
    if not IS_WIN:
        return False
    k32 = ctypes.windll.kernel32
    k32.CreateMutexW.restype = ctypes.c_void_p
    k32.CreateMutexW.argtypes = [ctypes.c_void_p, ctypes.c_bool, ctypes.c_wchar_p]
    _MUTEX = k32.CreateMutexW(None, False, "Local\\DeskBuddyHelper")
    return k32.GetLastError() == 183  # ERROR_ALREADY_EXISTS


def message_box(text, wait=True):
    if not IS_WIN:
        print(text)
        return

    def show():
        ctypes.windll.user32.MessageBoxW(None, text, APP_NAME, 0x40 | 0x10000)  # info icon, foreground

    if wait:
        show()
    else:
        threading.Thread(target=show, daemon=True).start()


RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"


def set_autostart(enable):
    """Start DeskBuddyHelper.exe when you sign in to Windows (current user only)."""
    if not (IS_WIN and FROZEN):
        return
    import winreg
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, winreg.KEY_SET_VALUE) as k:
        if enable:
            winreg.SetValueEx(k, "DeskBuddyHelper", 0, winreg.REG_SZ, f'"{sys.executable}"')
        else:
            try:
                winreg.DeleteValue(k, "DeskBuddyHelper")
            except FileNotFoundError:
                pass


def connection_text(cfg, ips, port):
    lines = [
        "Desk Buddy helper is running in the background.",
        "",
        "In the Desk Buddy app, tap the gear and enter:",
        f"    PC address:   {ips[0]}:{port}",
        f"    Pairing code: {cfg['pair_code']}",
    ]
    if len(ips) > 1:
        lines += ["", "If that address doesn't connect, try: " + ", ".join(f"{ip}:{port}" for ip in ips[1:])]
    lines += [
        "",
        f"Test from the phone's browser: http://{ips[0]}:{port}/buttons",
        "(\"wrong pairing code\" there means the connection works)",
        "",
        f"Buttons file: {CONFIG}",
        f"Log file: {LOG_FILE}",
    ]
    if FROZEN and IS_WIN:
        lines += ["", "It starts with Windows. To stop it, end DeskBuddyHelper.exe in Task Manager.",
                  "Open DeskBuddyHelper.exe again any time to see this info."]
    return "\n".join(lines)


def selftest(port, cfg):
    """Used by the GitHub build: start everything, read /state once, exit."""
    import urllib.request
    time.sleep(5)
    req = urllib.request.Request(f"http://127.0.0.1:{port}/state", headers={"X-Pair-Code": cfg["pair_code"]})
    try:
        with urllib.request.urlopen(req, timeout=5) as r:
            body = r.read().decode()
        req2 = urllib.request.Request(f"http://127.0.0.1:{port}/screen/info", headers={"X-Pair-Code": cfg["pair_code"]})
        with urllib.request.urlopen(req2, timeout=5) as r:
            print("SCREEN INFO", r.read().decode()[:1500], flush=True)
        if SCREEN and SCREEN.ok:
            req3 = urllib.request.Request(f"http://127.0.0.1:{port}/screen/stream?w=800",
                                          headers={"X-Pair-Code": cfg["pair_code"]})
            try:
                with urllib.request.urlopen(req3, timeout=10) as r:
                    head = r.read(200)
                    print("SCREEN FRAME", head[:80], flush=True)
            except Exception as e:
                print("SCREEN FRAME FAILED", e, flush=True)
        print("SELFTEST OK", body[:2000], flush=True)
        (APP_DIR / "selftest.json").write_text(body, encoding="utf-8")
        os._exit(0)
    except Exception as e:
        print("SELFTEST FAILED", e, flush=True)
        os._exit(1)


def main():
    ap = argparse.ArgumentParser(description=APP_NAME)
    ap.add_argument("--no-autostart", action="store_true", help="don't start with Windows")
    ap.add_argument("--remove-autostart", action="store_true", help="stop starting with Windows, then exit")
    ap.add_argument("--selftest", action="store_true", help=argparse.SUPPRESS)
    args = ap.parse_args()

    if args.remove_autostart:
        set_autostart(False)
        message_box("Desk Buddy helper will no longer start with Windows.")
        return

    redirect_output()
    set_dpi_aware()
    global SCREEN
    SCREEN = Screen()
    try:
        for m in list_monitors():
            log(f'Monitor {m["index"]}: {m["name"]} {m["w"]}x{m["h"]} at ({m["x"]},{m["y"]})'
                f'{" primary" if m["primary"] else ""}{" VIRTUAL" if m["virtual"] else ""}')
    except Exception as e:
        log(f"Couldn't list monitors: {e}")
    cfg = load_config()

    if not args.selftest and already_running():
        if INFO_FILE.exists():
            message_box(INFO_FILE.read_text(encoding="utf-8"))
        else:
            message_box("Desk Buddy helper is already running.")
        return

    server = None
    ports = FALLBACK_PORTS
    if cfg.get("port") in FALLBACK_PORTS:  # reuse last port so the phone's saved address keeps working
        ports = [cfg["port"]] + [p for p in FALLBACK_PORTS if p != cfg["port"]]
    for port in ports:
        try:
            server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
            break
        except OSError:
            print(f"Port {port} is blocked or busy on this PC, trying another...")
    if server is None:
        message_box("Desk Buddy helper couldn't open a network port. Restart the PC and try again.")
        return
    port = server.server_address[1]
    STATS.start()
    MIXER.start()
    MEDIA.start()

    ips = all_ips() or ["127.0.0.1"]
    if args.selftest:
        threading.Thread(target=selftest, args=(port, cfg), daemon=True).start()
    else:
        if not args.no_autostart:
            try:
                set_autostart(True)
            except Exception as e:
                log(f"Couldn't set start with Windows: {e}")
        text = connection_text(cfg, ips, port)
        changed = cfg.get("port") != port or cfg.get("ip") != ips[0]
        INFO_FILE.write_text(text, encoding="utf-8")
        if changed:
            cfg["port"], cfg["ip"] = port, ips[0]
            with open(CONFIG, "w", encoding="utf-8") as f:
                json.dump(cfg, f, indent=2)
            if FROZEN:  # first run, or the address changed: show it
                message_box(text, wait=False)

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
    log(f"Listening on port {port}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
