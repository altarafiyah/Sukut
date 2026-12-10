#!/usr/bin/env python3
"""Desktop bridge to Sukut's same-user Unix socket."""
# SPDX-License-Identifier: GPL-3.0-only
# Based on the supplied Sukut Toggle widget.

import argparse
import errno
import fcntl
import json
import os
from pathlib import Path
import shutil
import socket
import struct
import subprocess
import time


APP = "io.github.altarafiya.Sukut"
SOCKETS = {
    "native": "sukut/host.socket",
    "snap": "snap.sukut/sukut/host.socket",
    "flatpak": f"app/{APP}/sukut/host.socket",
}
MAX_REPLY = 1 << 20


class ControlError(RuntimeError):
    def __init__(self, code, detail=""):
        self.code = code
        self.detail = detail
        super().__init__(detail or code)


def runtime():
    return Path(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}")


def ask(path, fields, timeout=0.6):
    with socket.socket(socket.AF_UNIX, socket.SOCK_SEQPACKET) as channel:
        channel.settimeout(timeout)
        channel.connect(os.fspath(path))
        peer = channel.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, struct.calcsize("iii"))
        if struct.unpack("iii", peer)[1] != os.getuid():
            raise ControlError("invalid-host")
        channel.sendall("\x1f".join(fields).encode())
        reply, _, flags, _ = channel.recvmsg(MAX_REPLY)
    if flags & socket.MSG_TRUNC or reply[:1] not in (b"0", b"1"):
        raise ControlError("invalid-host")
    if reply.startswith(b"0"):
        raise ControlError("rejected", reply[1:].decode(errors="replace").strip())
    return reply[1:].decode()


def read(path):
    result = json.loads(ask(path, ["read"]))
    if (not isinstance(result, dict) or result.get("host") != 1
            or type(result.get("mode")) is not int or result["mode"] not in range(4)):
        raise ControlError("invalid-host")
    return result


def discover():
    reachable = []
    failed = []
    for variant, relative in SOCKETS.items():
        path = runtime() / relative
        try:
            reachable.append((variant, path, read(path)))
        except OSError as problem:
            if problem.errno not in (errno.ENOENT, errno.ECONNREFUSED, errno.ENOTDIR):
                failed.append(problem)
        except (ControlError, ValueError) as problem:
            failed.append(problem)

    active = [host for host in reachable if host[2]["mode"] > 0 or host[2].get("busy")]
    if len(active) > 1:
        raise ControlError("several-hosts")
    if active:
        return active[0]
    if failed:
        raise ControlError("unavailable") from failed[0]
    return reachable[0] if reachable else None


def state(host):
    if host is None:
        return {"ok": True, "running": False, "mode": 0, "preferred": 1, "background": 0,
                "busy": False, "setup": True}
    variant, _, present = host
    background_key = "advancedBackgroundDb" if present.get("advancedOptimized") is True else "optimizedBackgroundDb"
    return {
        "ok": True, "running": True, "variant": variant, "mode": present["mode"],
        "preferred": bounded_int(present, "preferredMode", 1, 3),
        "background": bounded_int(present, background_key, -20, 10, default=0),
        "liveBackground": present.get("liveBackground") is True,
        "busy": present.get("busy") is True, "setup": present.get("setupCompleted") is True,
        "attention": str(present.get("attention") or "")[:480],
    }


def bounded_int(settings, key, minimum, maximum, default=1):
    value = settings.get(key)
    return value if type(value) is int and minimum <= value <= maximum else default


def launchers():
    native = shutil.which("sukut")
    snap = "/snap/bin/sukut"
    if native and Path(native).parent != Path("/snap/bin"):
        yield "native", [native]
    if os.access(snap, os.X_OK):
        yield "snap", [snap]
    flatpak = shutil.which("flatpak")
    if flatpak:
        info = subprocess.run([flatpak, "info", APP], stdin=subprocess.DEVNULL,
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=5)
        if not info.returncode:
            yield "flatpak", [flatpak, "run", APP]


def start_process(arguments):
    # Keep the launcher independent of Plasma's executable worker.
    subprocess.Popen(arguments, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                     stderr=subprocess.DEVNULL, start_new_session=True)


def start_host():
    first = next(launchers(), None)
    if first is None:
        raise ControlError("not-installed")
    variant, command = first
    start_process([*command, "--tray"])
    path = runtime() / SOCKETS[variant]
    limit = time.monotonic() + 10
    while time.monotonic() < limit:
        try:
            return variant, path, read(path)
        except (FileNotFoundError, ConnectionRefusedError, TimeoutError):
            time.sleep(0.15)
    raise ControlError("unavailable")


def set_filter(host, enabled):
    if host is None:
        if not enabled:
            return state(None)
        host = start_host()
    variant, path, before = host
    if before.get("busy"):
        raise ControlError("busy")
    if (before["mode"] > 0) == enabled:
        return state(host)
    if enabled and before.get("setupCompleted") is not True:
        raise ControlError("setup")
    mode = bounded_int(before, "preferredMode", 1, 3) if enabled else 0
    ask(path, ["select", str(mode)], timeout=25)
    after = read(path)
    if (after["mode"] > 0) != enabled:
        raise ControlError("rejected", str(after.get("attention") or "")[:480])
    return state((variant, path, after))


def set_control(host, action, value):
    if host is None:
        raise ControlError("setup")
    variant, path, before = host
    if before.get("busy"):
        raise ControlError("busy")
    if not before.get("setupCompleted"):
        raise ControlError("setup")
    if action == "mode":
        if before["mode"]:
            ask(path, ["select", str(value)], timeout=25)
        else:
            ask(path, ["settings", f"PreferredMode={value}"])
    else:
        if (before["mode"] or bounded_int(before, "preferredMode", 1, 3)) != 2:
            raise ControlError("optimized-only")
        if before.get("liveBackground") is not True:
            raise ControlError("update")
        ask(path, ["background", str(value)])
    return state((variant, path, read(path)))


def change(action, value=None):
    flags = os.O_CREAT | os.O_RDWR | os.O_CLOEXEC | os.O_NOFOLLOW
    with os.fdopen(os.open(runtime() / "sukut-toggle.lock", flags, 0o600), "r+") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as problem:
            raise ControlError("busy") from problem
        host = discover()
        if action in ("on", "off"):
            return set_filter(host, action == "on")
        return set_control(host, action, value)


def open_app():
    host = discover()
    if host:
        ask(host[1], ["open"], timeout=2)
        return state(host)
    first = next(launchers(), None)
    if first is None:
        raise ControlError("not-installed")
    start_process(first[1])
    return state(None)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("status", "on", "off", "open", "mode", "background"))
    parser.add_argument("value", type=int, nargs="?")
    args = parser.parse_args()
    values = {"mode": range(1, 4), "background": range(-20, 11)}
    if args.action in values and args.value not in values[args.action]:
        parser.error(f"invalid {args.action} value")
    if args.action not in values and args.value is not None:
        parser.error("this action does not take a value")
    try:
        if args.action == "status":
            result = state(discover())
        elif args.action == "open":
            result = open_app()
        else:
            result = change(args.action, args.value)
    except ControlError as problem:
        result = {"ok": False, "error": problem.code, "detail": problem.detail[:480]}
    except (OSError, ValueError, subprocess.SubprocessError):
        result = {"ok": False, "error": "unavailable"}
    print(json.dumps(result, ensure_ascii=True))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())

