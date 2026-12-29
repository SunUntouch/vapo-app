"""
BLE explorer for Storz & Bickel devices (read-only!).

  python tools/ble_dump.py scan             -> list devices nearby
  python tools/ble_dump.py dump <ADDRESS>   -> all services/characteristics + readable values
  python tools/ble_dump.py watch <ADDRESS> [seconds] -> record notifications
                                               (Venty: additionally sends STATUS polls)

Requires: pip install bleak
"""
import asyncio
import sys
import time

from bleak import BleakClient, BleakScanner

SB_SUFFIX = "-5354-4f52-5a26-4249434b454c"
VENTY_CTRL = "00000001" + SB_SUFFIX


def hexs(b: bytes) -> str:
    return " ".join(f"{x:02x}" for x in b)


def ascii_of(b: bytes) -> str:
    return "".join(chr(x) if 32 <= x < 127 else "." for x in b)


async def scan():
    print("Scanning 8 s ...")
    found = await BleakScanner.discover(timeout=8.0, return_adv=True)
    for addr, (dev, adv) in sorted(found.items(), key=lambda kv: -kv[1][1].rssi):
        name = dev.name or adv.local_name or "?"
        mark = " <-- S&B?" if any(k in name.upper() for k in ("VOLCANO", "VENTY", "VEAZY", "S&B", "STORZ")) else ""
        print(f"{addr}  rssi={adv.rssi:4}  {name}{mark}")


async def dump(addr: str):
    async with BleakClient(addr, timeout=20.0) as c:
        print(f"Connected to {addr}\n")
        for svc in c.services:
            print(f"[Service] {svc.uuid}  {svc.description}")
            for ch in svc.characteristics:
                props = ",".join(ch.properties)
                line = f"   {ch.uuid}  ({props})"
                if "read" in ch.properties:
                    try:
                        v = bytes(await c.read_gatt_char(ch))
                        line += f"\n        = [{len(v)}] {hexs(v)}   '{ascii_of(v)}'"
                        if len(v) in (2, 4):
                            line += f"   u{len(v)*8}le={int.from_bytes(v, 'little')}"
                    except Exception as e:  # noqa: BLE001
                        line += f"\n        ! read fehlgeschlagen: {e}"
                print(line)


async def watch(addr: str, seconds: float):
    async with BleakClient(addr, timeout=20.0) as c:
        t0 = time.monotonic()

        def cb(ch, data: bytearray):
            print(f"{time.monotonic()-t0:7.2f}s  {ch.uuid[:8]}  [{len(data)}] {hexs(bytes(data))}")

        notify_chars = [ch for s in c.services for ch in s.characteristics if "notify" in ch.properties]
        for ch in notify_chars:
            try:
                await c.start_notify(ch, cb)
                print(f"notify on: {ch.uuid}")
            except Exception as e:  # noqa: BLE001
                print(f"notify failed {ch.uuid}: {e}")

        is_venty = any(ch.uuid.lower() == VENTY_CTRL for ch in notify_chars)
        if is_venty:
            # Read requests only (mask = 0) -> changes nothing on the device
            for cmd in (0x02, 0x1D, 0x01, 0x04, 0x05, 0x06):
                await c.write_gatt_char(VENTY_CTRL, bytes([cmd]) + bytes(19), response=False)
                await asyncio.sleep(0.2)

        end = t0 + seconds
        while time.monotonic() < end:
            if is_venty:
                await c.write_gatt_char(VENTY_CTRL, bytes([0x01]) + bytes(19), response=False)
            await asyncio.sleep(0.5)


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return
    cmd = sys.argv[1]
    if cmd == "scan":
        asyncio.run(scan())
    elif cmd == "dump" and len(sys.argv) >= 3:
        asyncio.run(dump(sys.argv[2]))
    elif cmd == "watch" and len(sys.argv) >= 3:
        asyncio.run(watch(sys.argv[2], float(sys.argv[3]) if len(sys.argv) > 3 else 30))
    else:
        print(__doc__)


if __name__ == "__main__":
    main()
