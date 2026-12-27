"""Taps through Health Connect on an emulator as a person would, with the shrunk release app installed.
Leaves a picture of every step in the folder given."""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

APP = "io.github.yuntianlong2002.ringpile"
out = sys.argv[1]
step = 0

def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=60).stdout
    return r if binary else r.decode(errors="replace")

def shot(name):
    global step
    step += 1
    open(f"{out}/{step}-{name}.png", "wb").write(adb("exec-out", "screencap", "-p", binary=True))

def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    try:
        root = ET.fromstring(adb("shell", "cat", "/sdcard/ui.xml"))
    except ET.ParseError:
        return []
    return [(n.get("text") or n.get("content-desc") or "", [int(x) for x in re.findall(r"\d+", n.get("bounds"))]) for n in root.iter("node")]

def find(*texts, seconds=25):
    end = time.time() + seconds
    while time.time() < end:
        there = nodes()
        # The emulator's own launcher gets stuck at times. This app getting stuck is for the check to find.
        if any("isn't responding" in t and "Ringpile" not in t for t, _ in there):
            for box in [b for t, b in there if t.strip() == "Wait"]:
                adb("shell", "input", "tap", str((box[0] + box[2]) // 2), str((box[1] + box[3]) // 2))
            time.sleep(2)
            continue
        for want in texts:
            for text, box in there:
                if text.strip() == want:
                    return want, box
        time.sleep(1)
    return None, None

def tap(*texts):
    want, box = find(*texts)
    if not box:
        shot("not-found")
        sys.exit(f"nothing on the screen says {texts}: {[t for t, _ in nodes() if t]}")
    adb("shell", "input", "tap", str((box[0] + box[2]) // 2), str((box[1] + box[3]) // 2))
    time.sleep(2)

adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", f"{APP}/md.thomas.openoura.MainActivity", "-a", "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE")
time.sleep(4)
shot("page")
tap("Write to Health Connect")
time.sleep(3)
shot("android-asks")
# Only the first app that ever asks gets this one.
if find("Get started", seconds=3)[1]:
    tap("Get started")
    shot("android-asks-what")
tap("Allow all")
shot("all-chosen")
tap("Allow")
time.sleep(4)
shot("turned-on")
said = [t for t, _ in nodes() if t]
print("\n".join(said))
# The tests left two years of nights there, under this same app's name.
tap("Remove what this app wrote")
tap("Yes, remove it")
removed = find("Removed.")[1]
shot("removed")
log = adb("logcat", "-d")
open(f"{out}/logcat.txt", "w").write("\n".join(l for l in log.splitlines() if re.search(r"openoura|ringpile|AndroidRuntime|HealthConnect", l, re.I)))
ok = removed and any(t.startswith("Allowed: sleep") for t in said) and "Written." in said and f"Process: {APP}" not in log
sys.exit(0 if ok else "the page does not say it worked")
