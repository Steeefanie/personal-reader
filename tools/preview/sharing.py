"""Read-only screen sharing, bound only to the selected EasyTier IPv4 address."""
from __future__ import annotations

import hashlib
import ipaddress
import os
from pathlib import Path
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = Path(__file__).resolve().parent
VIEWER_FILES = {"/": ("viewer.html", "text/html"), "/viewer.css": ("viewer.css", "text/css"),
                "/viewer.js": ("viewer.js", "text/javascript")}


def interface(address=None):
    if address is None:
        if os.name != "nt":
            raise ValueError("请通过 --easytier 指定虚拟网卡 IPv4 地址及前缀。")
        # Read the active Windows tunnel address, never the EasyTier configuration.
        command = (
            "Get-NetIPAddress -AddressFamily IPv4 -AddressState Preferred | "
            "Where-Object { $_.InterfaceAlias -eq 'etgame' -or $_.InterfaceAlias -like 'EasyTier*' } | "
            "ForEach-Object { $_.IPAddress + '/' + $_.PrefixLength }"
        )
        result = subprocess.run(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", command],
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=12, check=True,
        )
        candidates = result.stdout.decode("ascii").split()
        if len(candidates) != 1:
            raise ValueError("未找到唯一的 EasyTier IPv4 地址，请检查虚拟网卡。")
        address = candidates[0]
    iface = ipaddress.IPv4Interface(address)
    private = any(iface.network.subnet_of(ipaddress.IPv4Network(block))
                  for block in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10"))
    if not private or iface.network.prefixlen >= 32 or iface.ip in (iface.network.network_address,
                                                                   iface.network.broadcast_address):
        raise ValueError("请使用 EasyTier 私有网段的 IPv4 主机地址及前缀。")
    return iface


class Frames:
    """Coalesce concurrent requests. No screen captures are saved to disk."""
    def __init__(self, capture):
        self.capture = capture
        self.lock = threading.Lock()
        self.valid_until = 0.0

    def get(self):
        # Share one capture with overlapping viewers. A slow ADB read should not add
        # a second waiting period before the next interactive frame can start.
        requested = time.monotonic()
        with self.lock:
            if requested >= self.valid_until:
                data = self.capture()
                self.latest = data, '"' + hashlib.sha256(data).hexdigest() + '"'
                self.valid_until = max(requested + .09, time.monotonic())
            return self.latest


def respond(handler, data, mime, tag=None):
    unchanged = tag and handler.headers.get("If-None-Match") == tag
    handler.send_response(304 if unchanged else 200)
    if tag:
        handler.send_header("ETag", tag)
    handler.send_header("Content-Type", mime if mime.startswith("image") else mime + "; charset=utf-8")
    handler.send_header("Content-Length", str(len(data)))
    handler.send_header("Cache-Control", "no-store")
    handler.send_header("Cross-Origin-Resource-Policy", "same-origin")
    handler.send_header("Content-Security-Policy", "default-src 'self'; img-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'")
    handler.send_header("X-Content-Type-Options", "nosniff")
    handler.end_headers()
    if not unchanged:
        try:
            handler.wfile.write(data)
        except (BrokenPipeError, ConnectionAbortedError, ConnectionResetError):
            pass


class ViewerHandler(BaseHTTPRequestHandler):
    timeout = 10

    def log_message(self, *args):
        pass

    def do_GET(self):
        address = self.server.server_address
        if self.headers.get("Host") != f"{address[0]}:{address[1]}":
            return self.send_error(403)
        if self.path in VIEWER_FILES:
            filename, mime = VIEWER_FILES[self.path]
            respond(self, (HERE / filename).read_bytes(), mime)
        elif self.path == "/frame.png":
            try:
                data, tag = self.server.frames.get()
                respond(self, data, "image/png", tag)
            except (RuntimeError, subprocess.SubprocessError, OSError):
                self.send_error(503)
        else:
            self.send_error(404)

    def do_POST(self):
        self.send_error(405)


class ViewerServer(ThreadingHTTPServer):
    allow_reuse_address = False

    def __init__(self, iface, port, frames):
        self.network = iface.network
        self.frames = frames
        super().__init__((str(iface.ip), port), ViewerHandler)

    def verify_request(self, request, client_address):
        return ipaddress.IPv4Address(client_address[0]) in self.network


class Sharing:
    def __init__(self, port, frames, address=None):
        self.port = port
        self.frames = frames
        self.address = address
        self.server = None
        self.lock = threading.Lock()

    @property
    def url(self):
        server = self.server
        return f"http://{server.server_address[0]}:{self.port}/" if server else ""

    def set_enabled(self, enabled):
        with self.lock:
            if enabled and not self.server:
                server = ViewerServer(interface(self.address), self.port, self.frames)
                threading.Thread(target=server.serve_forever, args=(.15,), daemon=True).start()
                self.server = server
                print(f"EasyTier 只读预览  {self.url}", flush=True)
            elif not enabled and self.server:
                self.server.shutdown()
                self.server.server_close()
                self.server = None
