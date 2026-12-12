"""Minimal CONNECT proxy for live search tests on Android emulators without NAT egress.

Bind to localhost and expose it to the emulator with `adb reverse tcp:18888 tcp:18888`.
Only use for testing: requests are tunneled directly to the requested public host.
"""
from __future__ import annotations

import select
import socket
import socketserver
import urllib.parse


class Handler(socketserver.BaseRequestHandler):
    def handle(self) -> None:
        connect_accepted = False
        try:
            request = bytearray()
            while b"\r\n\r\n" not in request:
                chunk = self.request.recv(4096)
                if not chunk:
                    return
                request.extend(chunk)
                if len(request) > 65536:
                    raise ValueError("proxy request headers exceed 64 KiB")
            header_end = request.index(b"\r\n\r\n") + 4
            headers = bytes(request[:header_end])
            buffered_body = bytes(request[header_end:])
            first = headers.split(b"\r\n", 1)[0].decode("latin-1")
            method, target, _ = first.split(" ", 2)
            if method.upper() == "CONNECT":
                host, port = target.rsplit(":", 1)
                upstream = socket.create_connection((host, int(port)), timeout=20)
                self.request.sendall(b"HTTP/1.1 200 Connection Established\r\n\r\n")
                connect_accepted = True
                if buffered_body:
                    upstream.sendall(buffered_body)
            else:
                parsed = urllib.parse.urlsplit(target)
                upstream = socket.create_connection((parsed.hostname, parsed.port or 80), timeout=20)
                upstream.sendall(headers + buffered_body)
            self.request.setblocking(False)
            upstream.setblocking(False)
            while True:
                readable, _, _ = select.select([self.request, upstream], [], [], 30)
                if not readable:
                    return
                for source in readable:
                    data = source.recv(65536)
                    if not data:
                        return
                    (upstream if source is self.request else self.request).sendall(data)
        except Exception as error:
            if not connect_accepted:
                try:
                    self.request.sendall(f"HTTP/1.1 502 Bad Gateway\r\n\r\n{error!r}".encode())
                except OSError:
                    pass


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


if __name__ == "__main__":
    Server(("127.0.0.1", 18888), Handler).serve_forever()
