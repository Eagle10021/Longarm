"""
What is plugged into this device and how much data moves through each connection.

Reads counters the kernel shows to every user: no admin rights, no contents. Drives and network cards are counted in real
bytes. Other USB devices only have a transfer counter, so their speed is an estimate.
"""

import json
import pathlib
import time

USB = pathlib.Path("/sys/bus/usb/devices")
NET = pathlib.Path("/sys/class/net")
INTERVAL_S = 0.7
# What a device is, by the class of its interfaces, the most telling first
KINDS = (("08", "drive"), ("0e", "camera"), ("01", "audio"), ("07", "printer"), ("e0", "radio"), ("03", "input"))
# Rough bytes per transfer, for the devices without a byte counter
PER_TRANSFER = {"phone": 158000, "camera": 12000, "audio": 200, "radio": 64, "input": 16}
NAMES = {"drive": "USB drive", "camera": "Camera", "audio": "Audio device", "printer": "Printer", "input": "Input device"}


def _read(path, default=""):
    try:
        return path.read_text(errors="replace").strip()
    except OSError:
        return default


def _number(path):
    try:
        return float(_read(path) or 0)
    except ValueError:
        return 0.0


def _usb_device(dev):
    classes = {_read(i / "bInterfaceClass") for i in dev.glob(f"{dev.name}:*")}
    kind = next((k for c, k in KINDS if c in classes), "device")
    if "ff" in classes and "08" not in classes and _read(dev / "serial"):
        kind = "phone"  # MTP or ADB
    real = None
    if kind == "drive":
        real = [0, 0]
        for stat in dev.glob(f"{dev.name}:*/host*/target*/*/block/*/stat"):
            fields = _read(stat).split()
            if len(fields) > 6:
                real = [real[0] + int(fields[2]) * 512, real[1] + int(fields[6]) * 512]
    cards = list(dev.glob(f"{dev.name}:*/net/*/statistics"))
    if cards and not real:
        real = [sum(_number(c / f"{way}_bytes") for c in cards) for way in ("rx", "tx")]
    return {"name": _read(dev / "product") or NAMES.get(kind, "USB device"), "kind": kind, "mbps": _number(dev / "speed"),
            "transfers": _number(dev / "urbnum"), "bytes": real}


def _connections():
    found = {}
    for dev in USB.glob("[0-9]*-*"):
        # Hubs only pass data on, and what is built in isn't plugged into anything
        if ":" in dev.name or _read(dev / "bDeviceClass") == "09" or _read(dev / "removable") == "fixed":
            continue
        found[dev.name] = _usb_device(dev)
    for card in NET.glob("*"):
        if not (card / "device").exists() or _read(card / "operstate") != "up" or "/usb" in str(card.resolve()):
            continue
        wifi = (card / "wireless").exists()
        found[card.name] = {"name": "Wi-Fi" if wifi else "Network cable", "kind": "wifi" if wifi else "network",
                            "mbps": 0 if wifi else max(0, _number(card / "speed")), "transfers": 0,
                            "bytes": [_number(card / "statistics/rx_bytes"), _number(card / "statistics/tx_bytes")]}
    return found


class Ports:
    """Works out the speeds between two looks, for one watcher."""

    def __init__(self):
        self.last, self.at, self.smooth = {}, 0.0, {}

    def sample(self):
        now, found = time.monotonic(), _connections()
        seconds = max(0.05, now - self.at)
        answer = []
        for key, new in found.items():
            old = self.last.get(key)
            speed, estimate = [0, 0], new["bytes"] is None
            if old and old["name"] == new["name"]:
                if new["bytes"] and old["bytes"]:
                    speed = [max(0, b - a) / seconds for a, b in zip(old["bytes"], new["bytes"])]
                else:
                    most = new["mbps"] * 88000  # what is left of the connection's speed in practice
                    speed = [min(max(0, new["transfers"] - old["transfers"]) * PER_TRANSFER.get(new["kind"], 512) / seconds, most), 0]
            else:
                self.smooth[key] = [0, 0]
            self.smooth[key] = [s + (v - s) * 0.5 for s, v in zip(self.smooth[key], speed)]
            shown = [round(s) if s >= 20 else 0 for s in self.smooth[key]]
            answer.append({"id": key, "name": new["name"], "kind": new["kind"], "mbps": new["mbps"],
                           "in": shown[0], "out": shown[1], "estimate": estimate})
        self.smooth = {k: v for k, v in self.smooth.items() if k in found}
        self.last, self.at = found, now
        return sorted(answer, key=lambda p: (p["kind"] in ("network", "wifi"), p["name"].lower()))


def stream():
    """One line of JSON for each look, for as long as somebody watches."""
    ports = Ports()
    ports.sample()
    while True:
        time.sleep(INTERVAL_S)
        yield json.dumps(ports.sample())
