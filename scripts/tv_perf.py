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
PROFILE = os.environ.get("PERF_PROFILE", "1") == "1"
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
    focus_views = sorted(set(re.findall(r"focus=(\S+)", text)))
    unhandled = len(re.findall(r"handled=false", text))
    alloc = [int(m) for m in re.findall(r"alloc_kb=(\d+)", text)]
    gcs = [int(m) for m in re.findall(r" gc=(\d+)", text)]
    memory = {}
    if len(alloc) > 1:
        memory = {
            "alloc_mb": round((alloc[-1] - alloc[0]) / 1024, 1),
            "alloc_kb_per_key": round((alloc[-1] - alloc[0]) / (len(alloc) - 1)),
            "gc": gcs[-1] - gcs[0] if len(gcs) > 1 else None,
        }
    return {
        **memory,
        "focus_views": focus_views,
        "unhandled": unhandled,
        "count": len(values),
        "p50": round(statistics.median(values), 2),
        "p90": round(percentile(values, 0.9), 2),
        "max": round(max(values), 2),
        "total": round(sum(values), 1),
    }


def focused_node():
    xml = dump()
    try:
        root = ET.fromstring(xml)
    except Exception:
        return None
    for e in root.iter("node"):
        if e.get("focused") == "true":
            label = e.get("text") or e.get("content-desc") or ""
            for child in e.iter("node"):
                if not label:
                    label = child.get("text") or child.get("content-desc") or ""
            return {"bounds": e.get("bounds"), "label": label[:60], "class": e.get("class")}
    return None


TRACE_CONFIG = """
buffers { size_kb: 131072 fill_policy: RING_BUFFER }
data_sources {
  config {
    name: "linux.ftrace"
    ftrace_config {
      ftrace_events: "sched/sched_switch"
      ftrace_events: "sched/sched_wakeup"
      ftrace_events: "power/cpu_frequency"
      atrace_categories: "gfx"
      atrace_categories: "view"
      atrace_categories: "input"
      atrace_categories: "am"
      atrace_categories: "dalvik"
      atrace_apps: "%s"
      buffer_size_kb: 8192
      drain_period_ms: 500
    }
  }
}
data_sources {
  config {
    name: "linux.process_stats"
    process_stats_config { scan_all_processes_on_start: true }
  }
}
duration_ms: 120000
""" % PKG


def start_trace(name):
    try:
        result = subprocess.run(
            ["adb", "shell", "perfetto", "--background", "--txt", "-c", "-", "-o", f"/data/misc/perfetto-traces/{name}.pftrace"],
            input=TRACE_CONFIG,
            capture_output=True,
            text=True,
            timeout=60,
        )
        out = (result.stdout or "") + "\n" + (result.stderr or "")
    except Exception as error:
        out = str(error)
    log(f"[trace {name}] {out.strip()[:300]}")
    match = re.search(r"^\s*(\d+)\s*$", out, re.M)
    return match.group(1) if match else None


def stop_trace(name, pid):
    if not pid:
        return
    sh(f"kill -TERM {pid}")
    for attempt in range(20):
        time.sleep(1)
        if not sh(f"ls /proc/{pid} 2>/dev/null").strip():
            break
    adb("pull", f"/data/misc/perfetto-traces/{name}.pftrace", os.path.join(OUT, f"{name}.pftrace"))
    sh(f"rm -f /data/misc/perfetto-traces/{name}.pftrace")


def scenario(name, action):
    sh(f"dumpsys gfxinfo {PKG} reset")
    adb("logcat", "-c")
    trace_pid = start_trace(name)
    time.sleep(1.0)
    started = time.time()
    action()
    time.sleep(1.5)
    stop_trace(name, trace_pid)
    gfx = sh(f"dumpsys gfxinfo {PKG} framestats")
    open(os.path.join(OUT, f"{name}_gfx.txt"), "w").write(gfx)
    logs = adb("logcat", "-d", "-s", "TvPerf:I")
    open(os.path.join(OUT, f"{name}_keys.txt"), "w").write(logs)
    entry = {
        "seconds": round(time.time() - started, 1),
        "summary": parse_summary(gfx),
        "phases": parse_framestats(gfx),
        "keys": key_times(logs),
        "focus": focused_node(),
        "window_focus": (re.search(r"mCurrentFocus=.*", sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedWindow'")) or [""])[0][:160],
    }
    results[name] = entry
    if entry["focus"] is None:
        open(os.path.join(OUT, f"{name}_viewtree.txt"), "w").write(sh("dumpsys activity top"))
    screenshot(name)
    log(f"[{name}] {json.dumps(entry)}")


def rail_toggles():
    for attempt in range(5):
        press("KEYCODE_DPAD_LEFT", 8, "0.05")
        time.sleep(1.2)
        press("KEYCODE_DPAD_RIGHT")
        time.sleep(1.2)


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
dexopt = sh(f"dumpsys package {PKG} | grep -A3 'Dexopt state'")
log(f"[dexopt] {' '.join(dexopt.split())[:400]}")
start_dir = os.path.dirname(sh(f"pm path {PKG}").strip().replace("package:", "", 1))
log(f"[odex_install] {' '.join(sh(f'ls -l {start_dir}/oat/*/').split())[:400]}")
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

scenario("home_row_end", lambda: press("KEYCODE_DPAD_RIGHT", 30, "0.05"))
scenario("home_after_row_end", lambda: press("KEYCODE_DPAD_UP", 2))
scenario("rail_toggle", rail_toggles)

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


def dismiss_permission():
    for attempt in range(3):
        visible = texts(dump())
        if any(word in visible for word in ["While using the app", "Only this time", "Deny", "Don't allow", "Allow"]):
            press("KEYCODE_BACK")
            time.sleep(1.5)
        else:
            break


press("KEYCODE_DPAD_LEFT", 10, "0.05")
scenario("tab_switch", tab_switches)
dismiss_permission()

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
dismiss_permission()


def playback_state():
    out = sh("dumpsys media_session")
    block = out[out.find(PKG):][:1500] if PKG in out else ""
    match = re.search(r"state=PlaybackState \{state=(\d+)", block)
    return match.group(1) if match else "unknown"


go_rail(0)
sh(
    "am start -a android.media.action.MEDIA_PLAY_FROM_SEARCH -e query 'Daft Punk Get Lucky' "
    f"-n {PKG}/moe.rukamori.archivetune.MainActivity"
)
time.sleep(35)
dismiss_permission()
log(f"[playback] state={playback_state()}")
screenshot("playing_start")
press("KEYCODE_BACK")
time.sleep(3)
go_rail(0)
press("KEYCODE_DPAD_RIGHT")
time.sleep(4)
log(f"[playback] state={playback_state()}")
scenario("idle_playing", lambda: time.sleep(8))
scenario("home_playing", lambda: (press("KEYCODE_DPAD_DOWN", 8), press("KEYCODE_DPAD_UP", 8)))
go_rail(2)
press("KEYCODE_DPAD_RIGHT")
time.sleep(3)
scenario("library_idle_playing", lambda: time.sleep(6))

def profile(name, action, seconds):
    pid = (sh(f"pidof {PKG}").split() or [""])[0]
    if not pid:
        log(f"[simpleperf {name}] app not running")
        return
    data = f"/data/local/tmp/{name}.data"
    recorder = subprocess.Popen(
        ["adb", "shell", f"simpleperf record --app {PKG} -e cpu-clock -f 400 --call-graph dwarf,16384 --duration {seconds} -o {data}"],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    time.sleep(3)
    action()
    try:
        recorded = recorder.communicate(timeout=seconds + 120)[0]
    except Exception:
        recorder.kill()
        recorded = "timeout"
    log(f"[simpleperf {name}] {' '.join(recorded.split())[:400]}")
    for kind, extra in (("self", ""), ("children", "--children")):
        text = sh(f"simpleperf report -i {data} --tids {pid} {extra} --sort symbol -n --percent-limit 0.3", timeout=600)
        open(os.path.join(OUT, f"profile_{name}_{kind}.txt"), "w").write(text)
        log(f"[simpleperf {name} {kind}] {len(text.splitlines())} lines")
    threads = sh(f"simpleperf report -i {data} --sort tid,comm -n --percent-limit 1", timeout=300)
    open(os.path.join(OUT, f"profile_{name}_threads.txt"), "w").write(threads)
    adb("pull", data, os.path.join(OUT, f"{name}.data"), timeout=300)


if PROFILE:
    go_rail(0)
    press("KEYCODE_DPAD_RIGHT")
    time.sleep(3)
    profile("home_nav", lambda: (press("KEYCODE_DPAD_DOWN", 10, "0.4"), press("KEYCODE_DPAD_UP", 10, "0.4")), 16)
    go_rail(0)
    press("KEYCODE_DPAD_RIGHT")
    time.sleep(1)
    press("KEYCODE_DPAD_DOWN", 2)
    time.sleep(1)

    def open_pages():
        for _ in range(3):
            press("KEYCODE_DPAD_CENTER")
            time.sleep(4)
            press("KEYCODE_BACK")
            time.sleep(3)
            press("KEYCODE_DPAD_RIGHT")
            time.sleep(1)

    profile("open_page", open_pages, 30)
    profile(
        "next_song",
        lambda: (sh("input keyevent KEYCODE_MEDIA_NEXT"), time.sleep(9), sh("input keyevent KEYCODE_MEDIA_NEXT")),
        22,
    )

apk_dir = os.path.dirname(sh(f"pm path {PKG}").strip().replace("package:", "", 1))
odex = sh(f"ls -l {apk_dir}/oat/*/")
log(f"[odex] {' '.join(odex.split())[:400]}")
json.dump(results, open(os.path.join(OUT, "results.json"), "w"), indent=2)
log("done")
