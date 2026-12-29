import os, re, subprocess, time, json, urllib.parse
import xml.etree.ElementTree as ET

PKG = "com.textstudio.editor"
DATA = f"/data/data/{PKG}"
os.makedirs("out", exist_ok=True)
results, failures = {}, []

def adb(*args, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=300)
    if check and r.returncode:
        raise RuntimeError(f"adb {args}: {r.stderr.decode(errors='replace')}")
    return r.stdout.decode(errors="replace")

def sh(cmd, check=True):
    return adb("shell", cmd, check=check)

def nodes():
    for _ in range(5):
        out = sh("uiautomator dump /sdcard/ui.xml", check=False)
        if "dumped to" in out:
            found = list(ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml")).iter("node"))
            # The emulator's own launcher is slow to start and may put up a "not responding" box.
            labels = {n.get("text"): n for n in found}
            if any("Launcher isn't responding" in (t or "") for t in labels) and "Wait" in labels:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", labels["Wait"].get("bounds")))
                sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
                time.sleep(3)
                continue
            return found
        time.sleep(1)
    return []

def texts():
    return [n.get("text") for n in nodes() if n.get("text")]

def shot(name):
    with open(f"out/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)

def tap(match, timeout=30, verify=True):
    """Taps the text. If nothing on screen changes, the tap was lost and is sent again."""
    end = time.time() + timeout
    while time.time() < end:
        found = nodes()
        for n in found:
            if re.fullmatch(match, n.get("text", "")):
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
                sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
                if not verify:
                    return
                before = [m.get("text") for m in found]
                for _ in range(4):
                    time.sleep(1.5)
                    if [m.get("text") for m in nodes()] != before:
                        return
                print(f"::warning::tap on {match} changed nothing, sending it again")
                break
        else:
            time.sleep(1)
    shot("missing")
    raise RuntimeError(f"not on screen or not responding: {match}; saw {texts()}")

def expect(match, timeout=30):
    end = time.time() + timeout
    while time.time() < end:
        seen = texts()
        if any(re.fullmatch(match, t) for t in seen):
            return
        time.sleep(1)
    raise RuntimeError(f"expected {match}; saw {seen}")

def crashes():
    log = adb("logcat", "-d", "-b", "crash")
    return log if PKG in log else ""

def launch():
    sh(f"am force-stop {PKG}")
    out = sh(f"am start -W -n {PKG}/com.textstudio.app.MainActivity")
    time.sleep(3)
    return int(re.search(r"TotalTime: (\d+)", out).group(1))

def write(path, content):
    with open("out/tmp", "w", encoding="utf-8") as f:
        f.write(content)
    adb("push", "out/tmp", "/data/local/tmp/seed")
    uid = sh(f"stat -c %u {DATA}").strip()
    sh(f"cp /data/local/tmp/seed {path} && chown {uid}:{uid} {path} && restorecon {path}")

def project(pid, name, layers, video="", duration=8000):
    def rec(d):
        return "\t".join(f"{k}={urllib.parse.quote_plus(str(v))}" for k, v in d.items())
    head = dict(v=1, id=pid, name=name, aspect="REEL", bg=-15462369, video=video, image="", duration=duration)
    return "\n".join([rec(head)] + [rec(l) for l in layers]) + "\n"

STYLED = [
    dict(id=1, text="नमस्ते दुनिया क्षत्रिय विद्यालय", y=0.3, color2=-16711681, outline=0.05, shadow=0.05, glow=0.2,
         bold="true", start=0, end=8000, anim=3000, **{"in": "TYPEWRITER"}),
    dict(id=2, text="Kaise ho dosto aaj hum seekhenge", y=0.55, box=-1728053248, start=0, end=8000, anim=3000, **{"in": "WORDS"}),
    dict(id=3, text="Hello world", y=0.75, start=0, end=8000, loop="PULSE"),
]
STATIC = [dict(id=1, text="एक स्थिर कैप्शन", y=0.8, box=-1728053248, glow=0.2, start=0, end=8000)]

def seed(pid, content):
    write(f"{DATA}/files/projects/{pid}.tsp", content)

def files(folder):
    return [f for f in sh(f"ls /sdcard/{folder}/TextStudio", check=False).split("\n")
            if f.strip() and not f.startswith(".") and "No such" not in f]

def export(item, folder, label):
    before = set(files(folder))
    tap("Export")
    tap(item, verify=False)
    start = time.time()
    while time.time() - start < 420:
        new = set(files(folder)) - before
        if new:
            results[label] = round(time.time() - start, 1)
            time.sleep(2)
            tap("OK")
            return new.pop().strip()
        if crashes():
            break
        time.sleep(0.5)
    shot("export-failed")
    raise RuntimeError(f"{item} produced no file")

def open_project(name):
    """Taps a project until its editor appears; a busy emulator can swallow a tap."""
    for attempt in range(4):
        tap(name)
        for _ in range(8):
            if "▶" in texts():
                return
            time.sleep(1)
        where = [(n.get("text"), n.get("bounds")) for n in nodes() if n.get("text") == name]
        print(f"::warning::tap {attempt + 1} on {name} did not open it, {where}")
    raise RuntimeError(f"{name} does not open; saw {texts()}")

def playback(label):
    tap("▶", verify=False)  # reading the screen would wait until playback has finished
    time.sleep(1)
    sh(f"dumpsys gfxinfo {PKG} reset")
    time.sleep(5)
    info = sh(f"dumpsys gfxinfo {PKG}")
    def number(pattern):
        m = re.search(pattern, info)
        return int(m.group(1)) if m else None
    results[label] = dict(frames=number(r"Total frames rendered: (\d+)"), janky=number(r"Janky frames: (\d+)"),
                          p50_ms=number(r"50th percentile: (\d+)ms"), p90_ms=number(r"90th percentile: (\d+)ms"),
                          p99_ms=number(r"99th percentile: (\d+)ms"))
    time.sleep(5)  # let it reach the end so the screen is idle again

def three(label):
    times = []
    for _ in range(3):
        export("Video MP4", "Movies", label)
        times.append(results[label])
    results[label] = sorted(times)

def measure(tag):
    seed("perf", project("perf", "PerfProject", STYLED))
    seed("still", project("still", "StillProject", STATIC))
    results[f"{tag}_cold_start_ms"] = sorted(launch() for _ in range(5))[2]
    open_project("PerfProject")
    shot(f"{tag}-editor")
    playback(f"{tag}_playback")
    three(f"{tag}_export_animated_s")
    tap("←")
    open_project("StillProject")
    three(f"{tag}_export_static_s")
    tap("←")
    sh(f"rm {DATA}/files/projects/perf.tsp {DATA}/files/projects/still.tsp")

adb("root"); adb("wait-for-device"); time.sleep(5)
time.sleep(60)  # let the freshly booted emulator settle
sh("settings put global window_animation_scale 0")
results["old_apk_bytes"] = os.path.getsize("old.apk")
results["new_apk_bytes"] = os.path.getsize("new.apk")
try:
    # Old app: make a real version 1 project through its own screens.
    adb("install", "old.apk"); adb("logcat", "-c")
    launch(); tap("English"); tap("Reel 9:16"); tap(r"\+ Text"); time.sleep(2); tap("←")
    measure("old")
    saved = sh(f"cat {DATA}/files/projects/*.tsp")

    # Upgrade in place.
    adb("install", "-r", "new.apk"); adb("logcat", "-c")
    launch(); expect("Project 1"); expect("Your text")
    open_project("Project 1"); expect("Your text"); tap("←")
    assert sh(f"cat {DATA}/files/projects/*.tsp") == saved, "old project changed on upgrade"
    results["upgrade_keeps_old_project_and_language"] = "pass"
    measure("new")

    # Manual update check.
    launch(); tap(r"Check for update \(.*\)"); expect("You have the latest version.|Could not check.*")
    results["update_check_message"] = [t for t in texts() if "latest" in t or "Could not" in t]

    # Damaged file is opened with safe values and the original is kept.
    bad = "v=1\tid=bad\tname=Damaged\tduration=oops\nid=1\ttext=still+here\tx=NaN\tsize=999999\n"
    seed("bad", bad)
    seed("junk", "not a project")
    launch(); expect("Damaged"); open_project("Damaged"); expect("still here"); shot("damaged"); tap("←")
    assert sh(f"cat {DATA}/files/projects/bad.tsp.*.bak") == bad, "backup differs"
    assert sh(f"cat {DATA}/files/projects/junk.tsp") == "not a project"
    results["damaged_file_backup"] = "pass"

    # Still pictures and subtitles.
    open_project("Damaged"); export("Image PNG", "Pictures", "png_export_s"); export("Transparent PNG", "Pictures", "clear_png_s")
    export("Subtitles SRT", "Download", "srt_export_s"); tap("←")

    # Video background: preview through ExoPlayer and export on top of it.
    seed("clip", project("clip", "ClipSource", STATIC, duration=3000))
    launch(); open_project("ClipSource"); name = export("Video MP4", "Movies", "clip_source_s"); tap("←")
    rows = sh("content query --uri content://media/external/video/media --projection _id:_display_name")
    media = re.search(rf"_id=(\d+), _display_name={re.escape(name)}", rows).group(1)
    seed("video", project("video", "VideoProject", STYLED, video=f"content://media/external/video/media/{media}", duration=3000))
    launch(); open_project("VideoProject"); time.sleep(3); shot("video-preview"); tap("▶"); time.sleep(6)
    export("Video MP4", "Movies", "export_over_video_s"); tap("←")
    results["video_background"] = "pass"

    # The other two languages.
    for now, pick, sample in (("English", "Hinglish", "Naya project"), ("Hinglish", "हिन्दी", "नया प्रोजेक्ट")):
        tap(now); tap(pick); expect(sample); shot(pick)
    results["languages"] = "pass"
except Exception as e:
    failures.append(repr(e))
    shot("failure")
if crashes():
    failures.append(crashes()[-3000:])
open("out/logcat.txt", "w").write(adb("logcat", "-d", check=False))
results["failures"] = failures
print(json.dumps(results, indent=1, ensure_ascii=False))
json.dump(results, open("out/results.json", "w"), indent=1, ensure_ascii=False)
if failures:
    lines = [l for l in adb("logcat", "-d", check=False).split("\n") if re.search(r"textstudio|ANR in|FATAL", l)]
    print("::warning::" + "%0A".join(lines[-25:])[-3500:])
for f in failures:
    print("::error::" + f.replace("\n", "%0A")[:2000])
print("::notice::" + json.dumps(results, ensure_ascii=False)[:3500])
raise SystemExit(1 if failures else 0)
