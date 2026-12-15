"""Run the two reader styles on a disposable SDK emulator and serve its controls on loopback."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import subprocess
import sys
import threading
import time
import webbrowser
from http.client import HTTPConnection, HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from sharing import Frames, Sharing, interface, respond

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = ROOT / "work"
WIN = os.name == "nt"
AVD = "ReaderPreview35"
PORT = 5584
SERIAL = f"emulator-{PORT}"
NAMESPACE = "top.steeefanie.leafreader"
PACKAGES = (NAMESPACE + ".preview", NAMESPACE + ".preview.paper")
APKS = (ROOT / "app/build/outputs/apk/preview/app-preview.apk",
        ROOT / "app/build/outputs/apk/paperPreview/app-paperPreview.apk")
HOST = "127.0.0.1"
PAGES = {"library", "drive", "settings", "reader"}
STATIC = {"/": ("index.html", "text/html"), "/style.css": ("style.css", "text/css"),
          "/app.js": ("app.js", "text/javascript")}
LIMITS = {
    "night": (0, 1), "gridColumns": (2, 6), "cardRadius": (0, 40),
    "horizontalInset": (8, 36), "navigationHeight": (48, 80), "titleSize": (20, 44),
    "accentColor": (0, 0xffffff), "clearTintAlpha": (0, 255), "frostBlurQuarterDp": (0, 100),
    "refractionPercent": (0, 200), "edgeLightPercent": (0, 200), "shadowPercent": (0, 200),
    "pressLightPercent": (0, 200), "frostOpacityPercent": (0, 150),
}


def executable(path):
    return str(path) + (".exe" if WIN else "")


def configure():
    if (WORK / "android-sdk").is_dir():
        os.environ.setdefault("ANDROID_HOME", str(WORK / "android-sdk"))
    if not os.environ.get("ANDROID_HOME"):
        raise RuntimeError("请设置 ANDROID_HOME，指向已有的 Android SDK。")
    sdk = Path(os.environ["ANDROID_HOME"])
    java = next((WORK / "toolchain/jdk-ready").glob("jdk*"), None)
    if java:
        os.environ.setdefault("JAVA_HOME", str(java))
    os.environ.setdefault("GRADLE_USER_HOME", str(WORK / "gradle-home"))
    os.environ.setdefault("ANDROID_USER_HOME", str(WORK / "android-user"))
    os.environ["ANDROID_AVD_HOME"] = str(WORK / "preview-avd")
    return sdk


def build(rebuild):
    sources = [ROOT / "build.gradle.kts", ROOT / "settings.gradle.kts", ROOT / "app/build.gradle.kts"]
    for source in ("main", "preview"):
        sources.extend((ROOT / "app/src" / source).rglob("*"))
    if not rebuild and all(apk.is_file() for apk in APKS):
        common = max(p.stat().st_mtime_ns for p in sources)

        def current(apk, source):
            built = apk.stat().st_mtime_ns
            files = (ROOT / "app/src" / source).rglob("*")
            return common <= built and all(p.stat().st_mtime_ns <= built for p in files)

        if current(APKS[0], "phone") and current(APKS[1], "paperPreview"):
            return
    tool = WORK / "toolchain/gradle-ready/gradle-8.14.3/bin/gradle.bat"
    if not WIN or not tool.exists():
        tool = ROOT / ("gradlew.bat" if WIN else "gradlew")
    command = [str(tool), "-PreaderPreview=true", ":app:assemblePreview", ":app:assemblePaperPreview", "--max-workers=4",
               "--console=plain", "-Pkotlin.compiler.execution.strategy=in-process"]
    subprocess.run(command, cwd=ROOT, check=True)


def checked_integer(value, low, high):
    if type(value) is not int or not low <= value <= high:
        raise ValueError
    return value


def state_data(values):
    if not isinstance(values, dict) or not {"night"} <= values.keys() <= LIMITS.keys():
        raise ValueError
    return ",".join(f"{key}:{checked_integer(value, *LIMITS[key])}" for key, value in values.items())


def gesture(data, width, height):
    def point(key):
        value = data.get(key)
        if not isinstance(value, list) or len(value) != 2:
            raise ValueError
        return [str(checked_integer(v, 0, n - 1)) for v, n in zip(value, (width, height))]

    start = point("from")
    if "to" not in data:
        return ["input", "tap", *start]
    duration = checked_integer(data.get("duration"), 60, 1500)
    return ["input", "swipe", *start, *point("to"), str(duration)]


class Emulator:
    def __init__(self, sdk):
        self.sdk = sdk
        self.adb = executable(sdk / "platform-tools/adb")
        self.serial = [self.adb, "-s", SERIAL]
        self.device = self.serial
        self.process = None
        self.lock = threading.Lock()
        self.paper = 0
        self.width, self.height = 720, 1520

    def run(self, *args, timeout=12, check=True):
        return subprocess.run([*self.device, *args], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                              timeout=timeout, check=check).stdout

    def shell(self, *args, **kwargs):
        return self.run("shell", *args, **kwargs).decode("utf8", "replace").strip()

    def is_preview(self):
        name = subprocess.run([*self.serial, "emu", "avd", "name"], stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL, timeout=5).stdout.splitlines()
        return bool(name and name[0].strip() == AVD.encode())

    def create(self):
        home = Path(os.environ["ANDROID_AVD_HOME"])
        home.mkdir(parents=True, exist_ok=True)
        if (home / f"{AVD}.ini").exists():
            return
        abi = "arm64-v8a" if platform.machine().lower() in ("aarch64", "arm64") else "x86_64"
        image = self.sdk / "system-images/android-35/google_apis" / abi
        if not (image / "system.img").exists():
            raise RuntimeError(f"缺少 Android 35 Google APIs 镜像（{abi}）。不会自动安装 SDK。")
        manager = self.sdk / "cmdline-tools/latest/bin" / ("avdmanager.bat" if WIN else "avdmanager")
        target = home / f"{AVD}.avd"
        subprocess.run([str(manager), "create", "avd", "-n", AVD, "-d", "pixel_4", "--path", str(target),
                        "-k", f"system-images;android-35;google_apis;{abi}"], input=b"no\n", check=True)
        config = target / "config.ini"
        text = config.read_text(encoding="utf8")
        for key, value in (("width", self.width), ("height", self.height), ("density", 280)):
            text = re.sub(rf"(?m)^hw\.lcd\.{key}\s*=.*$", f"hw.lcd.{key}={value}", text)
        config.write_text(text, encoding="utf8")

    def start(self, window):
        subprocess.run([self.adb, "start-server"], check=True)
        if self.run("get-state", check=False).strip() != b"device":
            self.create()
            command = [executable(self.sdk / "emulator/emulator"), "-avd", AVD, "-port", str(PORT),
                       "-no-audio", "-no-boot-anim", "-no-snapshot", "-read-only", "-gpu", "host",
                       "-feature", "-Vulkan",
                       "-camera-back", "none", "-camera-front", "none"]
            if not window:
                command.append("-no-window")
            print("正在启动独立 Android 35 模拟器…", flush=True)
            self.process = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            for _ in range(150):
                if self.process.poll() is not None:
                    raise RuntimeError("模拟器启动失败，请检查虚拟化支持与 5584 端口。")
                if self.shell("getprop", "sys.boot_completed", check=False) == "1":
                    break
                time.sleep(1)
            else:
                raise RuntimeError("等待模拟器启动超时。")
        if not self.is_preview():
            raise RuntimeError("5584 端口由其他模拟器使用，已停止操作。")
        # Bind frame and input commands to this specific transport, even if a port is reused.
        devices = subprocess.check_output([self.adb, "devices", "-l"], text=True)
        transport = re.search(rf"^{SERIAL}\s+device\s+.*transport_id:(\d+)", devices, re.M)
        if not transport:
            raise RuntimeError("无法确认预览模拟器的连接。")
        self.device = [self.adb, "-t", transport[1]]
        self.shell("settings", "put", "system", "screen_off_timeout", "2147483647")
        self.shell("svc", "power", "stayon", "true")
        self.shell("input", "keyevent", "KEYCODE_WAKEUP")
        self.shell("wm", "dismiss-keyguard")
        size = re.findall(r"(\d+)x(\d+)", self.shell("wm", "size"))
        self.width, self.height = map(int, size[-1])
        for package, apk in zip(PACKAGES, APKS):
            stamp = hashlib.sha256(apk.read_bytes()).hexdigest()
            if self.shell("run-as", package, "cat", "files/preview-build", check=False) == stamp:
                continue
            print(f"正在部署 {apk.name}…", flush=True)
            if b"Success" not in self.run("install", "-r", str(apk), timeout=120):
                raise RuntimeError("预览包安装失败，请检查模拟器状态。")
            self.shell("run-as", package, "mkdir", "-p", "files")
            subprocess.run([*self.device, "shell", "run-as", package, "tee", "files/preview-build"],
                           input=stamp.encode(), check=True, stdout=subprocess.DEVNULL)
        self.open(self.paper)

    def open(self, paper):
        launch = f"{PACKAGES[paper]}/{NAMESPACE}.library.LibraryActivity"
        self.shell("am", "start", "-W", "-n", launch, timeout=40)
        self.paper = paper

    def stop(self):
        if self.process is not None and self.process.poll() is None:
            if self.is_preview():
                subprocess.run([*self.serial, "emu", "kill"], timeout=8, check=False)
            else:
                self.process.terminate()

    def frame(self):
        frame = self.run("exec-out", "screencap", "-p")
        if not frame.startswith(b"\x89PNG\r\n\x1a\n"):
            raise RuntimeError
        return frame

    def command(self, data):
        action = data.get("action")
        paper = checked_integer(data.get("paper", self.paper), 0, 1)
        if paper != self.paper and action not in ("state", "open"):
            raise ValueError  # Ignore input from a tab still showing the other edition.
        if action == "open":
            if self.run("get-state", check=False).strip() == b"device":
                self.open(paper)
            else:
                self.device = self.serial
                self.paper = paper
                self.start(False)
        elif action == "back":
            self.shell("input", "keyevent", "KEYCODE_BACK")
        elif action == "gesture":
            self.shell(*gesture(data, self.width, self.height))
        elif action in ("state", "page"):
            value = state_data(data.get("values")) if action == "state" else data.get("page")
            if action == "page" and value not in PAGES:
                raise ValueError
            if paper != self.paper:
                self.open(paper)
            receiver = f"{PACKAGES[paper]}/{NAMESPACE}.preview.PreviewReceiver"
            output = self.shell("am", "broadcast", "--receiver-foreground", "-n", receiver, "--es", action, value)
            if "result=-1" not in output:
                raise RuntimeError
        else:
            raise ValueError


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send_data(self, content, mime="text/plain"):
        respond(self, content, mime)

    def sharing_status(self):
        info = {"url": self.server.sharing.url, "supported": WIN or bool(self.server.sharing.address),
                "manual": bool(self.server.sharing.address)}
        self.send_data(json.dumps(info).encode(), "application/json")

    def allowed(self):
        host = f"{HOST}:{self.server.server_port}"
        if self.headers.get("Host") != host:
            return False
        if self.command == "GET" and self.path == "/" and self.headers.get("Sec-Fetch-Mode") == "navigate":
            return True
        return (self.headers.get("Origin", f"http://{host}") == f"http://{host}"
                and self.headers.get("Sec-Fetch-Site") in (None, "none", "same-origin"))

    def do_GET(self):
        if not self.allowed():
            return self.send_error(403)
        if self.path in STATIC:
            filename, mime = STATIC[self.path]
            self.send_data((HERE / filename).read_bytes(), mime)
        elif self.path == "/sharing":
            self.sharing_status()
        elif self.path == "/frame.png":
            try:
                self.send_data(self.server.frames.get()[0], "image/png")
            except (BrokenPipeError, ConnectionResetError):
                pass
            except (subprocess.SubprocessError, RuntimeError):
                self.send_error(503)
        else:
            self.send_error(404)

    def do_POST(self):
        if not self.allowed() or self.headers.get("Content-Type") != "application/json" or self.path != "/control":
            return self.send_error(403)
        try:
            size = checked_integer(int(self.headers.get("Content-Length", "0")), 1, 2048)
            data = json.loads(self.rfile.read(size))
            if not isinstance(data, dict):
                raise ValueError
            device = self.server.emulator
            if data.get("action") == "share":
                if type(data.get("enabled")) is not bool:
                    raise ValueError
                self.server.sharing.set_enabled(data["enabled"])
                self.sharing_status()
                return
            if data.get("action") == "stop":
                self.send_data(b"ok")
                self.server.shutdown()
                return
            with device.lock:
                device.command(data)
            self.send_data(b"ok")
        except (ValueError, TypeError, KeyError):
            self.send_error(400)
        except (subprocess.SubprocessError, RuntimeError, OSError):
            self.send_error(503)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--window", action="store_true", help="同时显示 Android 模拟器原生窗口")
    parser.add_argument("--build", action="store_true", help="强制执行增量构建")
    parser.add_argument("--no-browser", action="store_true")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--easytier", nargs="?", const="auto", metavar="IP/PREFIX",
                        help="开启 EasyTier 只读预览，Windows 可自动识别 etgame 虚拟网卡")
    args = parser.parse_args()
    url = f"http://{HOST}:{args.port}/"
    # Reopening the launcher should return to the active preview without replacing the device.
    if not args.no_browser:
        existing = HTTPConnection(HOST, args.port, timeout=15 if args.easytier else 1)
        try:
            existing.request("GET", "/")
            response = existing.getresponse()
            if response.status == 200 and response.read(512) == (HERE / "index.html").read_bytes()[:512]:
                if args.easytier:
                    existing.close()
                    expected = interface(None if args.easytier == "auto" else args.easytier)
                    existing.request("GET", "/sharing")
                    info = json.loads(existing.getresponse().read())
                    if info.get("url"):
                        if info["url"] != f"http://{expected.ip}:{args.port}/":
                            raise RuntimeError("当前实例正在其他地址共享，请结束旧预览后重新启动。")
                    elif args.easytier != "auto" or info.get("manual"):
                        raise RuntimeError("请先结束本机预览，再用指定的 EasyTier 地址启动。")
                    else:
                        existing.close()
                        existing.request("POST", "/control", b'{"action":"share","enabled":true}',
                                         {"Content-Type": "application/json"})
                        if existing.getresponse().status != 200:
                            raise RuntimeError("当前实例无法启用共享，请检查虚拟网卡并重新启动预览。")
                webbrowser.open(url)
                return
        except (OSError, HTTPException):
            pass
        finally:
            existing.close()
    device = Emulator(configure())
    with ThreadingHTTPServer((HOST, args.port), Handler) as server:
        server.emulator = device
        server.frames = Frames(device.frame)
        server.sharing = Sharing(server.server_port, server.frames,
                                 None if args.easytier == "auto" else args.easytier)
        build(args.build)
        try:
            device.start(args.window)
            if args.easytier:
                server.sharing.set_enabled(True)
            url = f"http://{HOST}:{server.server_port}/"
            print(f"图书预览  {url}    Ctrl+C 退出", flush=True)
            if not args.no_browser:
                webbrowser.open(url)
            server.serve_forever()
        finally:
            server.sharing.set_enabled(False)
            device.stop()


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
    except (OSError, RuntimeError, ValueError, subprocess.SubprocessError) as error:
        sys.exit(f"无法启动预览。{error}")
