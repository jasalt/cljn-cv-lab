#!/usr/bin/env python3
"""Minimal nREPL client: client.py <port> <code> [file]. Prints value/err replies."""
import socket, sys

def enc(x):
    if isinstance(x, int): return b"i%de" % x
    if isinstance(x, str): x = x.encode()
    if isinstance(x, bytes): return b"%d:%s" % (len(x), x)
    if isinstance(x, dict): return b"d" + b"".join(enc(k) + enc(v) for k, v in sorted(x.items())) + b"e"
    if isinstance(x, list): return b"l" + b"".join(enc(v) for v in x) + b"e"

def dec(f):
    c = f.read(1)
    if c == b"i": return int(f.readline_until(b"e"))
    if c == b"l":
        out = []
        while f.peek() != b"e": out.append(dec(f))
        f.read(1); return out
    if c == b"d":
        out = {}
        while f.peek() != b"e": k = dec(f); out[k] = dec(f)
        f.read(1); return out
    n = int(c + f.readline_until(b":")); return f.read(n).decode()

class R:
    def __init__(s, sock): s.s, s.buf = sock, b""
    def fill(s, n):
        while len(s.buf) < n:
            d = s.s.recv(65536)
            if not d: raise EOFError
            s.buf += d
    def read(s, n): s.fill(n); r, s.buf = s.buf[:n], s.buf[n:]; return r
    def peek(s): s.fill(1); return s.buf[:1]
    def readline_until(s, end):
        r = b""
        while (c := s.read(1)) != end: r += c
        return r

port, code = int(sys.argv[1]), sys.argv[2]
msg = {"op": "eval", "id": "1", "ns": "repro", "code": code}
if len(sys.argv) > 3: msg.update(file=sys.argv[3], line=1, column=1)
sock = socket.create_connection(("127.0.0.1", port))
sock.sendall(enc(msg))
r = R(sock)
while True:
    m = dec(r)
    for k in ("value", "err"):
        if k in m: print(f"{k}: {m[k].splitlines()[1] if k == 'err' else m[k]}")
    if "done" in m.get("status", []): break
