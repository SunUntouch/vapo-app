#!/usr/bin/env python3
"""Takes the store screenshots and the Android pictures of the manual on an emulator, German and English, dark.

Usage: python tools/store_screenshots.py emulator-5582 --apk <release.apk> [--locale en-US|de-DE] [--only control,tile,...]

Before: `./gradlew :shared:exportDemoData` (demo sessions, workflows and devices) and a RELEASE build of the app, because
the debug build is called "Vapo Debug". Needs an emulator image whose adb may be root (one without Google Play; made with
Android 17, 1080 x 2400) and Python with Pillow. Start the emulator with -read-only -gpu host: the script replaces the data of
the app, empties the home screen and changes language, time zone and clock. It refuses to run on a real phone.

Writes fastlane/metadata/android/<locale>/images/phoneScreenshots/<nn>_<name>.png and, for the manual, the three pictures
that cannot be rendered on the desktop: docs/manual/images/<de|en>/{widgets-home-screen,notification-control,quick-settings-tile}.png.
"""
import argparse
import io
import json
import math
import os
import pathlib
import re
import subprocess
import tempfile
import time
from xml.etree import ElementTree

from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
SDK = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or os.path.expanduser("~/Android/Sdk")
ADB = f"{SDK}/platform-tools/adb"
PACKAGE = "io.github.sununtouch.vapocontrol"
CLASSES = "sunny.app.sb.vapo"  # package of the classes, not the application ID
DEMO_DATA = ROOT / "shared/build/demo-data"
LOCALES = {"en-US": "en", "de-DE": "de"}
CLOCK = "1830"  # the demo sessions lie before 2026-03-14 18:30 in Berlin, see exportDemoData
DAY = "0314"
VOLCANO = "DEMO:VOLCANO"
APP_DATA = f"/data/data/{PACKAGE}/files"
TILE = f"custom({PACKAGE}/{CLASSES}.tile.HeaterTileService)"
WIDE_TILES = f"{TILE},bt,dnd"  # only a wide tile shows the temperatures
TILES = f"{WIDE_TILES},flashlight,rotation,airplane,screenrecord,battery"  # Android 17 undoes a list of five or fewer
LAUNCHER = "com.android.launcher3"
HOME_LAYOUT = f"/data/data/{LAUNCHER}/databases/launcher.db"
PIN_BUTTONS = ["Add to home screen", "Zum Startbildschirm hinzufügen"]  # of Android, in the languages of LOCALES

# Texts of the app the script taps, as in i18n/Strings.kt and ExportDemoData.kt
WORDS = {
    "en": {
        "heater": "Heater", "pump": "Pump", "remote": "Remote", "workflows": "Workflows", "history": "History", "statistics": "Statistics", "month": "Month",
        "app settings": "App settings", "notifications": "Notifications and widgets", "customize": "Customize widgets…",
        "widgets": ["+ Control widget", "+ Favorites widget"], "stairs": "Balloon stairs", "evening": "Evening balloon", "note": "Lemony, very smooth",
    },
    "de": {
        "heater": "Heizung", "pump": "Pumpe", "remote": "Fernbedienung", "workflows": "Abläufe", "history": "Verlauf", "statistics": "Statistik", "month": "Monat",
        "app settings": "App-Einstellungen", "notifications": "Benachrichtigung und Widgets", "customize": "Widgets anpassen…",
        "widgets": ["+ Steuer-Widget", "+ Favoriten-Widget"], "stairs": "Ballon-Treppe", "evening": "Feierabend-Ballon", "note": "Zitronig, sehr mild",
    },
}


class Device:
    """The emulator, reached with adb."""

    def __init__(self, serial):
        self.serial = serial

    def adb(self, *arguments):
        try:
            return subprocess.run([ADB, "-s", self.serial, *map(str, arguments)], capture_output=True, check=False, timeout=120).stdout
        except subprocess.TimeoutExpired:
            raise SystemExit("the emulator does not answer any more: start it again, then go on with --locale and --only") from None

    def shell(self, command):
        return self.adb("shell", command).decode("utf-8", "replace").replace("\r", "")

    def put(self, target, content):
        """Writes a file through cat, so that owner, rights and label of an existing one stay."""
        with tempfile.TemporaryDirectory() as folder:
            local = pathlib.Path(folder, "file")
            local.write_bytes(content)
            self.adb("push", local, "/data/local/tmp/put")
        self.shell(f"cat /data/local/tmp/put > '{target}'; rm /data/local/tmp/put")

    def screen(self):
        return Image.open(io.BytesIO(self.adb("exec-out", "screencap", "-p"))).convert("RGB")

    def nodes(self):
        """The elements on the screen; empty while something moves all the time (uiautomator waits for a quiet screen)."""
        self.shell("rm -f /sdcard/view.xml; uiautomator dump /sdcard/view.xml > /dev/null 2>&1")
        text = self.shell("cat /sdcard/view.xml 2>/dev/null").replace("\u202f", " ").replace("\u00a0", " ")
        return list(ElementTree.fromstring(text).iter("node")) if text.startswith("<?xml") else []

    def find(self, *labels, tries=6):
        """The middle of the first element whose text or description is one of [labels]."""
        for _ in range(tries):
            for node in self.nodes():
                if node.get("text") in labels or node.get("content-desc") in labels:
                    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
                    return (left + right) // 2, (top + bottom) // 2
            time.sleep(1)
        raise SystemExit(f"not on the screen: {' / '.join(labels)}")

    def scroll_to(self, label):
        """Scrolls down until [label] stands well above the bar at the bottom."""
        for _ in range(12):
            for node in self.nodes():
                if label in (node.get("text"), node.get("content-desc")) and int(re.findall(r"\d+", node.get("bounds"))[3]) < 2050:
                    return
            self.shell("input swipe 540 1800 540 1000 400")
            time.sleep(1.2)
        raise SystemExit(f"not on this page: {label}")

    def tap(self, *labels, wait=1.5):
        x, y = self.find(*labels)
        self.tap_at(x, y, wait)

    def tap_at(self, x, y, wait=1.5):
        self.shell(f"input tap {x} {y}")
        time.sleep(wait)


def wallpaper():
    """A plain dark gradient of our own, so that no picture of somebody else gets into ours."""
    small = Image.new("RGB", (270, 600))
    for y in range(small.height):
        for x in range(small.width):
            glow = max(0.0, 1 - math.hypot((x - 270) / 270, (y - 560) / 600) / 1.15) ** 1.6
            small.putpixel((x, y), tuple(round(dark + (warm - dark) * glow) for dark, warm in zip((24, 24, 34), (120, 58, 34))))
    file = io.BytesIO()
    small.resize((1080, 2400), Image.BICUBIC).save(file, "PNG")
    return file.getvalue()


def set_up_system(device, locale):
    """Language of Android (texts around the tile and in the shade), clock, dark mode, wallpaper, quick settings."""
    device.adb("root")
    time.sleep(3)
    if "root" not in device.shell("id -un"):
        raise SystemExit("this emulator image allows no root, take one without Google Play")
    device.shell("settings put global hide_error_dialogs 1; cmd uimode night yes; settings put system font_scale 1.0; svc power stayon true; "
                 "settings put system screen_off_timeout 1800000; settings put system accelerometer_rotation 0; settings put system user_rotation 0; "
                 "settings put system time_12_24 24; settings put global auto_time 0; settings put global auto_time_zone 0; cmd alarm set-timezone Europe/Berlin; "
                 "settings put secure immersive_mode_confirmations confirmed; cmd overlay enable com.android.internal.systemui.navbar.gestural; "
                 "settings put global sysui_demo_allowed 1")
    folder = "/data/system/users/0"
    for name in ("wallpaper", "wallpaper_orig"):
        device.put(f"{folder}/{name}", wallpaper())
    device.shell(f"chown system:system {folder}/wallpaper*; chmod 600 {folder}/wallpaper*")
    # Language and wallpaper are read when Android starts: restart it, but not its graphics (stop; start), which can take the emulator down
    device.shell(f"setprop persist.sys.locale {locale}; setprop sys.boot_completed 0; setprop ctl.restart zygote")
    for _ in range(120):
        time.sleep(1)
        if device.shell("getprop sys.boot_completed").strip() == "1":
            break
    else:
        raise SystemExit("the emulator did not come back after the change of its language")
    time.sleep(12)
    device.shell(f"cmd statusbar set-tiles '{TILES}'; cmd statusbar set-large-tiles '{WIDE_TILES}'; wm dismiss-keyguard; input keyevent 3")


def quiet_shade(device):
    """Puts away the notices of the emulator itself (serial console, WiFi without internet)."""
    for key in device.shell("cmd notification list").split("\n"):
        if "|" in key and PACKAGE not in key:
            device.shell(f"cmd notification snooze --for 86400000 '{key}'")


def status_bar(device):
    """A tidy status bar: fixed time, full battery, no icons of notifications."""
    base = "am broadcast -a com.android.systemui.demo -e command"
    device.shell("; ".join(f"{base} {part} > /dev/null" for part in (
        "enter", f"clock -e hhmm {CLOCK}", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4 -e fully true",
        "network -e mobile hide", "status -e alarm hide", "notifications -e visible false")))


def start_app(device, language, changes=None):
    """Starts the app anew with the demo data at the demo time; [changes] go into its settings."""
    device.shell(f"cmd statusbar collapse; am force-stop {PACKAGE}; rm -rf {APP_DATA} /data/local/tmp/demo; mkdir -p {APP_DATA}; date {DAY}{CLOCK}2026")
    device.adb("push", DEMO_DATA / language, "/data/local/tmp/demo")
    device.shell(f"mv /data/local/tmp/demo {APP_DATA}/data")
    if changes:
        settings = json.loads((DEMO_DATA / language / "settings.json").read_text("utf-8"))
        device.put(f"{APP_DATA}/data/settings.json", json.dumps({**settings, **changes}).encode())
    device.shell(f"chown -R $(stat -c %u:%g /data/data/{PACKAGE}) {APP_DATA}; restorecon -R {APP_DATA}; "
                 + "; ".join(f"pm grant {PACKAGE} android.permission.{name}" for name in ("POST_NOTIFICATIONS", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT"))
                 + f"; am start -W -n {PACKAGE}/{CLASSES}.MainActivity > /dev/null")
    time.sleep(3)


def connect(device):
    device.tap("Volcano Hybrid (demo)", "Volcano Hybrid (Demo)")


def heat(device, words, target="190", seconds=42):
    """The demo device heats 5 degrees a second."""
    device.tap(target)
    device.tap(words["heater"])
    time.sleep(seconds)


def shot_control(device, words):
    heat(device, words)


def shot_balloon(device, words):
    """The pump fills the chosen balloon at the target temperature: ring from heater orange to pump blue."""
    pump = device.find(words["pump"])
    heat(device, words, "185")
    device.tap_at(*pump, wait=12)


def shot_running(device, words):
    """A running workflow with its big remote control, in the first pump step."""
    device.tap(words["stairs"])
    remote = device.find(words["remote"])
    time.sleep(28)
    device.tap_at(*remote, wait=6)


def shot_workflows(device, words):
    device.tap(words["workflows"])


def shot_editor(device, words):
    device.tap(words["workflows"])
    device.tap(words["evening"])
    device.tap_at(678, 1385, wait=3)  # the block "195°": the lanes are drawn, their blocks are no elements of their own
    device.shell("input swipe 540 1950 540 1495 1500")  # down to the chosen step and the buttons for new ones
    time.sleep(2)


def shot_session(device, words):
    device.tap(words["history"])
    device.tap(words["note"])


def shot_statistics(device, words):
    device.tap(words["history"])
    device.tap(words["statistics"])
    device.tap(words["month"])


def shot_design(device, words):
    device.tap(words["app settings"])
    device.tap("Design")


def widget_ids(device):
    """The numbers of the control widget and the favorites widget on the home screen, in the order they were added."""
    return device.shell(f"sqlite3 {HOME_LAYOUT} 'select appWidgetId from favorites where appWidgetId > 0 order by appWidgetId'").split()


def pin_widgets(device, language, words):
    """An empty home screen with both widgets, added in the app like a user does; then in full width, one below the other."""
    device.shell(f"pm clear {LAUNCHER}; input keyevent 3")
    time.sleep(4)
    start_app(device, language)
    connect(device)
    device.tap(words["app settings"])
    device.scroll_to(words["notifications"])
    device.tap(words["notifications"])
    device.tap(words["customize"])
    for label in words["widgets"]:
        device.scroll_to(label)
        device.tap(label, wait=4)  # the page of the app has a title with the same words as the button of the dialog
        device.tap(*PIN_BUTTONS)
    device.shell("input keyevent 3")  # the launcher places them when it is seen the next time
    time.sleep(5)
    ids = widget_ids(device)
    if len(ids) != 2:
        raise SystemExit(f"two widgets expected on the home screen, found {ids}")
    device.shell(f"am force-stop {LAUNCHER}; sqlite3 {HOME_LAYOUT} 'delete from favorites where itemType = 0; "
                 f"update favorites set screen = 0, cellX = 0, spanX = 5, cellY = 0, spanY = 1 where appWidgetId = {ids[0]}; "
                 f"update favorites set screen = 0, cellX = 0, spanX = 5, cellY = 1, spanY = 2 where appWidgetId = {ids[1]}'; am force-stop {LAUNCHER}")


def bound_widgets(device):
    """Settings that bind both widgets to the demo Volcano (the app itself never binds one to a demo device)."""
    return {"widgetDevices": dict.fromkeys(widget_ids(device), VOLCANO), "widgetShowFavorites": False}


def shot_widgets(device, words):
    heat(device, words, seconds=24)
    device.shell("input keyevent 3")
    time.sleep(3)


def shot_shade(device, words):
    """Notification and tile while the heater is on."""
    heat(device, words, "185", seconds=16)
    device.shell("input keyevent 3")
    quiet_shade(device)
    time.sleep(3)
    device.shell("cmd statusbar expand-notifications")
    time.sleep(3)


def shot_tile(device, words):
    heat(device, words, "185", seconds=16)
    device.shell("input keyevent 3")
    time.sleep(3)
    device.shell("cmd statusbar expand-settings; sleep 1; cmd statusbar expand-settings")  # the first one stops at the notifications
    time.sleep(2)


# In the order in which the stores show them.
SHOTS = {
    "control": shot_control,
    "balloon": shot_balloon,
    "workflows": shot_workflows,
    "editor": shot_editor,
    "session": shot_session,
    "statistics": shot_statistics,
    "design": shot_design,
    "running": shot_running,
    "widgets": shot_widgets,
    "shade": shot_shade,
    "tile": shot_tile,
}


# The store shows these, in this order; the others are for the manual or for a different choice.
STORE = ["control", "balloon", "running", "workflows", "editor", "session", "statistics", "widgets", "shade", "design"]

# Pictures of the manual: name there, name here, part of the screen (left, top, right, bottom)
MANUAL = {
    "widgets-home-screen": ("widgets", (0, 0, 1080, 1290)),
    "notification-control": ("shade", (0, 0, 1080, 1040)),
    "quick-settings-tile": ("tile", (0, 0, 1080, 1225)),
}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("serial")
    parser.add_argument("--apk", type=pathlib.Path, help="installed first")
    parser.add_argument("--locale", choices=list(LOCALES))
    parser.add_argument("--only", default="", help="names from SHOTS, separated by commas")
    parser.add_argument("--raw", type=pathlib.Path, help="also keep every whole screen here, as <de|en>-<name>.png")
    arguments = parser.parse_args()
    if not arguments.serial.startswith("emulator-"):
        raise SystemExit("only for emulators: the script replaces the data of the app")
    device = Device(arguments.serial)
    names = [name for name in arguments.only.split(",") if name] or list(SHOTS)
    if arguments.apk:
        device.adb("install", "-r", arguments.apk)
    for locale in [arguments.locale] if arguments.locale else list(LOCALES):
        language = LOCALES[locale]
        set_up_system(device, locale)
        if "widgets" in names:
            pin_widgets(device, language, WORDS[language])
        for name in names:
            start_app(device, language, bound_widgets(device) if name == "widgets" else None)
            connect(device)
            status_bar(device)
            SHOTS[name](device, WORDS[language])
            save(device.screen(), name, locale, arguments.raw)
            print(language, name, flush=True)


def save(screen, name, locale, raw):
    """Writes the screen to every place that shows it."""
    targets = [(raw / f"{LOCALES[locale]}-{name}.png", None)] if raw else []
    if name in STORE:
        targets.append((ROOT / f"fastlane/metadata/android/{locale}/images/phoneScreenshots/{STORE.index(name) + 1:02}_{name}.png", None))
    targets += [(ROOT / f"docs/manual/images/{LOCALES[locale]}/{target}.png", part) for target, (source, part) in MANUAL.items() if source == name]
    for target, part in targets:
        target.parent.mkdir(parents=True, exist_ok=True)
        (screen.crop(part) if part else screen).save(target, optimize=True)


if __name__ == "__main__":
    main()
