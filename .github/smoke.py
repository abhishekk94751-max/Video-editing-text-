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

def scroll_to(match):
    for _ in range(8):
        if any(re.fullmatch(match, t) for t in texts()):
            return
        sh("input swipe 500 2000 500 1750 400")
        time.sleep(1)
    raise RuntimeError(f"cannot scroll to {match}; saw {texts()}")

def pick_file(name):
    """Chooses a file from Downloads in the system file picker."""
    time.sleep(3)
    for _ in range(3):
        if name in texts():
            break
        roots = [n for n in nodes() if n.get("content-desc") == "Show roots"]
        if roots:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", roots[0].get("bounds")))
            sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
            time.sleep(2)
            tap("Downloads")
            time.sleep(2)
    tap(re.escape(name))

def check(label, action):
    """A check that is reported on its own, then the app is restarted for the next one."""
    try:
        action()
        results[label] = "pass"
    except Exception as e:
        results[label] = "FAIL"
        failures.append(f"{label}: {e!r}"[:900])
        shot(label)
    launch()

adb("root"); adb("wait-for-device"); time.sleep(5)
time.sleep(60)  # let the freshly booted emulator settle
sh("settings put global window_animation_scale 0")
def upgrade():
    adb("install", "old.apk"); adb("logcat", "-c")
    launch(); tap("English"); tap("Reel 9:16"); tap(r"\+ Text"); time.sleep(2); tap("←")
    seed("perf", project("perf", "PerfProject", STYLED))
    before = sh(f"cat {DATA}/files/projects/*.tsp")
    adb("install", "-r", "new.apk")
    launch(); expect("Project 1"); expect("PerfProject")
    open_project("Project 1"); expect("Your text"); tap("←")
    assert sh(f"cat {DATA}/files/projects/*.tsp") == before, "old project changed on upgrade"

def privacy():
    tap("Privacy"); expect("(?s).*checks GitHub.*"); tap("OK")

def back_button():
    open_project("PerfProject"); sh("input keyevent BACK"); expect("My projects")

def exports():
    open_project("PerfProject"); shot("editor")
    tap("▶", verify=False); time.sleep(10)
    export("Video MP4", "Movies", "video_export_s")
    export("Image PNG", "Pictures", "png_export_s"); export("Transparent PNG", "Pictures", "clear_png_s")
    export("Subtitles SRT", "Download", "srt_export_s"); tap("←")

def video_background():
    seed("clip", project("clip", "ClipSource", STATIC, duration=3000))
    launch(); open_project("ClipSource"); name = export("Video MP4", "Movies", "clip_source_s"); tap("←")
    rows = sh("content query --uri content://media/external/video/media --projection _id:_display_name")
    media = re.search(rf"_id=(\d+), _display_name={re.escape(name)}", rows).group(1)
    seed("video", project("video", "VideoProject", STYLED, video=f"content://media/external/video/media/{media}", duration=3000))
    launch(); open_project("VideoProject"); time.sleep(3); tap("▶", verify=False); time.sleep(6)
    export("Video MP4", "Movies", "export_over_video_s"); tap("←")

def import_subtitles():
    with open("out/test.srt", "w") as f:
        f.write("1\n00:00:01,000 --> 00:00:03,000\nimported cue\n")
    adb("push", "out/test.srt", "/sdcard/Download/smoke-cues.srt")
    sh("content call --method scan_volume --uri content://media --arg external_primary", check=False)
    seed("subs", project("subs", "SubsProject", STATIC))
    launch(); open_project("SubsProject"); tap("Canvas"); scroll_to(r"Import subtitles.*")
    tap(r"Import subtitles.*"); pick_file("smoke-cues.srt"); time.sleep(4); tap("←")
    assert "imported+cue" in sh(f"cat {DATA}/files/projects/subs.tsp"), "cue not imported"

def import_font():
    sh("cp /system/fonts/DancingScript-Regular.ttf /sdcard/Download/smoke-font.ttf")
    sh("content call --method scan_volume --uri content://media --arg external_primary", check=False)
    seed("font", project("font", "FontProject", STATIC))
    launch(); open_project("FontProject"); tap("Style"); scroll_to(r"Import font.*")
    tap(r"Import font.*"); pick_file("smoke-font.ttf"); time.sleep(4); shot("font"); tap("←")
    assert "smoke-font.ttf" in sh(f"ls {DATA}/files/fonts"), "font not copied"
    assert "font=file%3Asmoke-font.ttf" in sh(f"cat {DATA}/files/projects/font.tsp"), "font not applied"

def damaged_file():
    bad = "v=1\tid=bad\tname=Damaged\tduration=oops\nid=1\ttext=still+here\tx=NaN\n"
    seed("bad", bad); launch(); expect("Damaged"); open_project("Damaged"); expect("still here"); tap("←")
    assert sh(f"cat {DATA}/files/projects/bad.tsp.*.bak") == bad, "backup differs"

def languages():
    for now, pick, sample, private in (("English", "Hinglish", "Naya project", "Privacy"),
                                       ("Hinglish", "हिन्दी", "नया प्रोजेक्ट", "गोपनीयता")):
        tap(now); tap(pick); expect(sample); tap(private); shot(pick); tap("Theek hai|ठीक है")
    tap("हिन्दी"); tap("English")

def backup_restore():
    """Real Android backup and restore with the on-device test transport."""
    sh("bmgr enable true"); sh("bmgr transport com.android.localtransport/.LocalTransport")
    launch(); sh("input keyevent HOME"); time.sleep(3)  # a force-stopped app is not eligible for backup
    wanted = sorted(sh(f"ls {DATA}/files/projects").split())
    out = sh(f"bmgr backupnow {PKG}")
    assert f"Package {PKG} with result: Success" in out, out[-400:]
    stored = sh("find /data/data/com.android.localtransport/files -type f -name '*textstudio*'", check=False).split()
    for path in stored:
        print(f"::warning::backup file {path}: " + sh(f"tar -tf {path}", check=False).replace("\n", " ")[:900])
    print(f"::warning::{len(stored)} backup files; bmgr backupnow said: " + out.replace("\n", " ")[-400:])
    adb("logcat", "-c")
    sh(f"pm clear {PKG}")
    sets = sh("bmgr list sets")
    token = re.search(r"^\s*([0-9a-f]+)\s*:", sets, re.M).group(1)
    out = sh(f"bmgr restore {token} {PKG}")
    time.sleep(3)
    restored = sorted(sh(f"ls {DATA}/files/projects", check=False).split())
    if restored != wanted:
        lines = [l[30:] for l in adb("logcat", "-d").split("\n") if re.search(r"Backup|Restore|BkpXport|LocalTransport", l)]
        print("::warning::" + "%0A".join(lines[-30:])[-3500:])
    assert restored == wanted, f"restored {restored} of {wanted}: {out[-300:]}"
    results["restored_projects"] = len(restored)
    results["restored_fonts"] = sh(f"ls {DATA}/files/fonts", check=False).strip() or "none (cloud-style backup)"

def cache_leftovers():
    return [f for f in sh(f"ls {DATA}/cache", check=False).split() if f.startswith(("export", "background"))]

def pending_videos():
    rows = sh("content query --uri 'content://media/external/video/media?android:query-arg-match-pending=1' --projection _display_name:is_pending", check=False)
    return [r for r in rows.split("\n") if "is_pending=1" in r]

def start_video():
    tap("Export"); tap("Video MP4", verify=False)

def nothing_saved(before):
    time.sleep(45)  # longer than a whole export of this project takes
    assert set(files("Movies")) == before, f"a cancelled export left {set(files('Movies')) - before}"
    assert not cache_leftovers(), cache_leftovers()
    assert not pending_videos(), pending_videos()
    assert "Saved" not in texts(), "a cancelled export reported success"

def cancel_encoding():
    for pid, name, video in (("long", "LongProject", ""),):
        seed(pid, project(pid, name, STYLED, video=video, duration=20000))
    launch(); open_project("LongProject")
    before = set(files("Movies"))
    start_video(); time.sleep(3); tap("Cancel", verify=False)
    nothing_saved(before)
    start_video(); time.sleep(0.3); tap("Cancel", verify=False)  # while the background is being prepared
    nothing_saved(before)
    tap("\u2190")

def cancel_over_video():
    launch(); open_project("VideoProject"); time.sleep(3)
    before = set(files("Movies"))
    start_video(); time.sleep(2); tap("Cancel", verify=False)
    nothing_saved(before); tap("\u2190")

def rapid_restart():
    launch(); open_project("PerfProject")
    before = set(files("Movies"))
    for wait in (0.2, 2, 4):
        start_video(); time.sleep(wait); tap("Cancel", verify=False); time.sleep(1)
    export("Video MP4", "Movies", "export_after_restarts_s")
    time.sleep(20)
    new = set(files("Movies")) - before
    assert len(new) == 1, f"expected one video, got {new}"
    size = int(sh(f"stat -c %s '/sdcard/Movies/TextStudio/{new.pop().strip()}'"))
    assert size > 50_000, f"video is only {size} bytes"
    assert not cache_leftovers(), cache_leftovers()
    assert not pending_videos(), pending_videos()
    tap("\u2190")

def large_hindi_project():
    """Over the old 10 MB read limit: the previous version could not list it."""
    layers = [dict(id=i + 1, text="क" * 1000, y=0.8, start=i * 3000, end=i * 3000 + 2800) for i in range(1900)]
    content = project("large", "LargeHindi", layers, duration=5700000)
    assert 16_000_000 < len(content) < 32 * 1024 * 1024, len(content)
    seed("large", content)
    launch(); expect("LargeHindi", 90); open_project("LargeHindi"); time.sleep(20); tap("\u2190")
    expect("LargeHindi", 90)
    saved = sh(f"wc -c < {DATA}/files/projects/large.tsp")
    lines = sh(f"wc -l < {DATA}/files/projects/large.tsp")
    assert int(lines) == 1901 and int(saved) > 16_000_000, (lines, saved)
    results["large_project_bytes"] = int(saved)
    launch(); open_project("LargeHindi"); tap("\u2190")
    sh(f"rm {DATA}/files/projects/large.tsp")

def oversized_project():
    seed("huge", project("huge", "HugeProject", STATIC))
    sh(f"truncate -s 34000000 {DATA}/files/projects/huge.tsp")
    before = sh(f"md5sum {DATA}/files/projects/huge.tsp")
    launch(); expect("HugeProject"); expect("(?s)Too large to open.*"); shot("oversized")
    assert sh(f"md5sum {DATA}/files/projects/huge.tsp") == before, "oversized file changed"
    sh(f"rm {DATA}/files/projects/huge.tsp")

def play_build():
    adb("install", "-r", "play.apk")
    launch(); expect("My projects")
    assert not any("Check for update" in t for t in texts()), "Play build shows the updater"
    tap("Privacy"); expect("(?s).*no internet permission.*"); tap("OK")
    open_project("PerfProject"); export("Video MP4", "Movies", "play_video_export_s"); tap("←")
    open_project("VideoProject"); tap("▶", verify=False); time.sleep(6)
    export("Video MP4", "Movies", "play_export_over_video_s"); tap("←")

try:
    upgrade()
    results["upgrade_from_v0.1"] = "pass"
    for label, action in [("privacy", privacy), ("back_button", back_button), ("exports", exports),
                          ("video_background", video_background), ("cancel_encoding", cancel_encoding),
                          ("cancel_over_video", cancel_over_video), ("rapid_restart", rapid_restart),
                          ("large_hindi_project", large_hindi_project), ("oversized_project", oversized_project),
                          ("subtitle_import", import_subtitles),
                          ("font_import", import_font), ("damaged_file_backup", damaged_file),
                          ("languages", languages), ("play_build", play_build), ("backup_restore", backup_restore)]:
        check(label, action)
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
