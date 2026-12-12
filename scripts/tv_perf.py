#!/usr/bin/env python3
import json
import os
import re
import statistics
import subprocess
import time
import xml.etree.ElementTree as ET

PKG = os.environ.get("PROBE_PKG", "moe.rukamori.archivetune.debug")
OUT = os.environ.get("PERF_OUT", "perf-out")
GAP = os.environ.get("PERF_KEY_GAP", "0.12")
os.makedirs(OUT, exist_ok=True)
report = open(os.path.join(OUT, "report.txt"), "w")
results = {}


def adb(*args, timeout=120):
    try:
        return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout).stdout
    except Exception:
        return ""


def sh(command, timeout=240):
    return adb("shell", command, timeout=timeout)


def log(line):
    print(line, flush=True)
    report.write(line + "\n")
    report.flush()


def press(code, count=1, gap=GAP):
    source = "dpad" if "DPAD" in code else "keyboard"
    sh(f"for i in $(seq {count}); do input {source} keyevent {code}; sleep {gap}; done")


def dump():
    sh("uiautomator dump /sdcard/ui.xml")
    return sh("cat /sdcard/ui.xml")


def texts(xml):
    try:
        root = ET.fromstring(xml)
    except Exception:
        return []
    return [e.get("text") for e in root.iter("node") if e.get("text")]


def screenshot(name):
    subprocess.run(f"adb exec-out screencap -p > {OUT}/{name}.png", shell=True)


def percentile(values, fraction):
    if not values:
        return None
    ordered = sorted(values)
    index = min(len(ordered) - 1, max(0, int(round(fraction * (len(ordered) - 1)))))
    return ordered[index]


def parse_summary(text):
    summary = {}
    patterns = {
        "frames": r"Total frames rendered:\s*(\d+)",
        "janky": r"Janky frames:\s*(\d+)",
        "p50": r"50th percentile:\s*(\d+)ms",
        "p90": r"90th percentile:\s*(\d+)ms",
        "p95": r"95th percentile:\s*(\d+)ms",
        "p99": r"99th percentile:\s*(\d+)ms",
        "slow_ui": r"Number Slow UI thread:\s*(\d+)",
        "slow_draw": r"Number Slow issue draw commands:\s*(\d+)",
        "frame_deadline_missed": r"Number Frame deadline missed:\s*(\d+)",
    }
    for name, pattern in patterns.items():
        match = re.search(pattern, text)
        if match:
            summary[name] = int(match.group(1))
    return summary


def parse_framestats(text):
    rows = []
    header = None
    inside = False
    for line in text.splitlines():
        line = line.strip()
        if line == "---PROFILEDATA---":
            inside = not inside
            header = None
            continue
        if not inside or not line:
            continue
        cells = [c for c in line.split(",") if c != ""]
        if header is None:
            header = cells
            continue
        if len(cells) < len(header):
            continue
        row = dict(zip(header, cells))
        try:
            if int(row.get("Flags", "0")) != 0:
                continue
            rows.append({k: int(v) for k, v in row.items()})
        except ValueError:
            continue
    phases = {"ui": [], "input": [], "animation": [], "traversal": [], "render": [], "total": []}
    for row in rows:
        try:
            phases["input"].append((row["AnimationStart"] - row["HandleInputStart"]) / 1e6)
            phases["animation"].append((row["PerformTraversalsStart"] - row["AnimationStart"]) / 1e6)
            phases["traversal"].append((row["SyncQueued"] - row["PerformTraversalsStart"]) / 1e6)
            phases["ui"].append((row["SyncQueued"] - row["IntendedVsync"]) / 1e6)
            phases["render"].append((row["FrameCompleted"] - row["SyncStart"]) / 1e6)
            phases["total"].append((row["FrameCompleted"] - row["IntendedVsync"]) / 1e6)
        except KeyError:
            continue
    out = {}
    for name, values in phases.items():
        if values:
            out[name] = {
                "p50": round(percentile(values, 0.5), 2),
                "p90": round(percentile(values, 0.9), 2),
                "max": round(max(values), 2),
            }
    out["sampled_frames"] = len(rows)
    return out


def key_times(text):
    values = [int(m) / 1000.0 for m in re.findall(r"TvPerf.*?us=(\d+)", text)]
    if not values:
        return {}
    return {
        "count": len(values),
        "p50": round(statistics.median(values), 2),
        "p90": round(percentile(values, 0.9), 2),
        "max": round(max(values), 2),
        "total": round(sum(values), 1),
    }


def scenario(name, action):
    sh(f"dumpsys gfxinfo {PKG} reset")
    adb("logcat", "-c")
    started = time.time()
    action()
    time.sleep(1.5)
    gfx = sh(f"dumpsys gfxinfo {PKG} framestats")
    open(os.path.join(OUT, f"{name}_gfx.txt"), "w").write(gfx)
    logs = adb("logcat", "-d", "-s", "TvPerf:D")
    open(os.path.join(OUT, f"{name}_keys.txt"), "w").write(logs)
    entry = {
        "seconds": round(time.time() - started, 1),
        "summary": parse_summary(gfx),
        "phases": parse_framestats(gfx),
        "keys": key_times(logs),
    }
    results[name] = entry
    screenshot(name)
    log(f"[{name}] {json.dumps(entry)}")


def dismiss_dialogs():
    for attempt in range(8):
        xml = dump()
        visible = texts(xml)
        if "Install now" in visible:
            press("KEYCODE_BACK")
            time.sleep(2)
            continue
        if any(word in visible for word in ["Next", "Skip for now", "Start listening"]):
            press("KEYCODE_DPAD_CENTER")
            time.sleep(3)
            continue
        break


def go_rail(item):
    press("KEYCODE_DPAD_LEFT", 10, "0.05")
    time.sleep(0.8)
    press("KEYCODE_DPAD_UP", 5, "0.05")
    time.sleep(0.5)
    if item > 0:
        press("KEYCODE_DPAD_DOWN", item, "0.3")
    press("KEYCODE_DPAD_CENTER")
    time.sleep(5)


sh("settings put global window_animation_scale 1")
sh("settings put global transition_animation_scale 1")
sh("settings put global animator_duration_scale 1")
sh(f"monkey -p {PKG} 1")
time.sleep(25)
dismiss_dialogs()
time.sleep(10)
screenshot("home_start")

press("KEYCODE_DPAD_RIGHT")
time.sleep(2)
scenario("home_down", lambda: press("KEYCODE_DPAD_DOWN", 14))
scenario("home_right", lambda: press("KEYCODE_DPAD_RIGHT", 10))
scenario("home_up", lambda: press("KEYCODE_DPAD_UP", 14))

go_rail(2)
press("KEYCODE_DPAD_RIGHT")
time.sleep(2)
scenario("library_down", lambda: press("KEYCODE_DPAD_DOWN", 12))
scenario("library_right", lambda: press("KEYCODE_DPAD_RIGHT", 6))

go_rail(3)
press("KEYCODE_DPAD_RIGHT")
time.sleep(2)
scenario("settings_down", lambda: press("KEYCODE_DPAD_DOWN", 12))


def tab_switches():
    for target in [0, 2, 1, 0, 2, 0]:
        press("KEYCODE_DPAD_UP", 5, "0.05")
        if target > 0:
            press("KEYCODE_DPAD_DOWN", target, "0.2")
        press("KEYCODE_DPAD_CENTER")
        time.sleep(2.5)
        press("KEYCODE_DPAD_LEFT", 6, "0.05")


press("KEYCODE_DPAD_LEFT", 10, "0.05")
scenario("tab_switch", tab_switches)

go_rail(0)
press("KEYCODE_DPAD_RIGHT")
time.sleep(1)
press("KEYCODE_DPAD_DOWN", 2)
time.sleep(1)


def open_and_scroll():
    press("KEYCODE_DPAD_CENTER")
    time.sleep(4)
    press("KEYCODE_DPAD_DOWN", 8)
    press("KEYCODE_BACK")
    time.sleep(3)


scenario("open_page", open_and_scroll)

json.dump(results, open(os.path.join(OUT, "results.json"), "w"), indent=2)
log("done")
