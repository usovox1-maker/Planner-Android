#!/usr/bin/env python3
"""Real in-place upgrade smoke test using the published signed APK (disposable emulator only)."""
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "ru.planner.android"
ACTIVITY = PACKAGE + "/ru.planner.standalone.MainActivity"
EVIDENCE = pathlib.Path("upgrade-evidence")
EVIDENCE.mkdir(exist_ok=True)
TITLE = "PlannerUpgradeNote"
BODY = "PreserveNoteBody123"
TASK = "PlannerUpgradeTask"


def adb(*args, timeout=45):
    return subprocess.run(["adb", *args], check=True, capture_output=True, timeout=timeout).stdout


def snapshot():
    adb("shell", "uiautomator", "dump", "/sdcard/planner-upgrade.xml")
    return ET.fromstring(adb("shell", "cat", "/sdcard/planner-upgrade.xml"))


def text_matches(node, label):
    return any(label in node.get(a, "") for a in ("text", "content-desc"))


def visible_nodes(root, predicate):
    result = []
    for node in root.iter("node"):
        bounds = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
        if len(bounds) == 4 and bounds[2] > bounds[0] and bounds[3] > bounds[1] and predicate(node):
            result.append((node, bounds))
    return result


def wait_for(predicate, purpose, seconds=45):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            root = snapshot()
            result = predicate(root)
            if result:
                return result
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(1)
    raise RuntimeError("Timed out waiting for " + purpose)


def wait_text(label):
    wait_for(lambda root: visible_nodes(root, lambda n: text_matches(n, label)), label)


def tap_text(label, navigation=False):
    def find(root):
        nodes = visible_nodes(root, lambda n: text_matches(n, label))
        exact = [pair for pair in nodes if label in (pair[0].get("text"), pair[0].get("content-desc"))]
        return exact or nodes
    choices = wait_for(find, label)
    if navigation:
        chosen = max(choices, key=lambda n: n[1][3])
    else:
        chosen = min(choices, key=lambda n: (n[1][2]-n[1][0])*(n[1][3]-n[1][1]))
    x, y, right, bottom = chosen[1]
    adb("shell", "input", "tap", str((x+right)//2), str((y+bottom)//2))


def input_field(index, value):
    def find(root):
        nodes = visible_nodes(root, lambda n: n.get("class") == "android.widget.EditText")
        return sorted(nodes, key=lambda n: n[1][1]) if len(nodes) > index else None
    nodes = wait_for(find, f"edit field {index}")
    x, y, right, bottom = nodes[index][1]
    adb("shell", "input", "tap", str(x+(right-x)//3), str((y+bottom)//2))
    adb("shell", "input", "text", value.replace(" ", "%s"))
    wait_text(value)


def shot(name):
    (EVIDENCE / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))


def launch():
    adb("shell", "am", "start", "-n", ACTIVITY)
    wait_text("Планировщик")


def assert_version(code):
    output = adb("shell", "dumpsys", "package", PACKAGE).decode(errors="replace")
    if not re.search(r"\bversionCode=" + str(code) + r"\b", output):
        raise RuntimeError("Unexpected installed version; wanted " + str(code))


def assert_note(prefix):
    tap_text("Заметки", navigation=True)
    wait_text(TITLE)
    wait_text(BODY)
    shot(prefix + "-note")
    tap_text(TITLE)
    wait_for(lambda root: visible_nodes(root, lambda n: n.get("class") == "android.widget.EditText" and text_matches(n, TITLE)), "editable retained note title")
    wait_for(lambda root: visible_nodes(root, lambda n: n.get("class") == "android.widget.EditText" and text_matches(n, BODY)), "editable retained note body")
    tap_text("Отмена")


def assert_task(prefix):
    tap_text("План", navigation=True)
    wait_text(TASK)
    shot(prefix + "-task")


def main():
    if len(sys.argv) != 5:
        raise SystemExit("Usage: upgrade-test.py OLD.apk NEW.apk OLD_VERSION_CODE NEW_VERSION_CODE")
    old, new, old_code, new_code = sys.argv[1:]
    old_code, new_code = int(old_code), int(new_code)
    if old_code < 17 or new_code != old_code + 1:
        raise ValueError("Expected consecutive version codes starting at 17")
    adb("shell", "wm", "size", "1080x2520")
    adb("shell", "wm", "density", "420")
    adb("install", "-g", old, timeout=120)
    assert_version(old_code)
    launch()
    tap_text("Добавить дело")
    input_field(0, TASK)
    tap_text("Сохранить")
    wait_text(TASK)
    tap_text("Заметки", navigation=True)
    tap_text("Новая заметка")
    input_field(0, TITLE)
    input_field(1, BODY)
    tap_text("Сохранить")
    assert_note("before")
    assert_task("before")
    adb("shell", "am", "force-stop", PACKAGE)
    # No uninstall, clear, backup/restore, or database injection is performed.
    result = adb("install", "-r", new, timeout=120).decode()
    if "Success" not in result:
        raise RuntimeError("Android did not accept the in-place update")
    assert_version(new_code)
    launch()
    assert_task("after")
    assert_note("after")
    tap_text("Ещё", navigation=True)
    tap_text("Фильмы")
    input_field(0, "Crime 101")
    wait_text("Crime 101")
    wait_text("Постер фильма")
    shot("after-film-list")
    tap_text("Crime 101")
    wait_text("Постер фильма")
    wait_text("Редактировать")
    shot("after-film-detail")
    adb("shell", "am", "force-stop", PACKAGE)
    launch()
    assert_task("restart")
    print(f"PASS: real signed APK update {old_code} -> {new_code}; task, note and bundled film poster verified.")
    (EVIDENCE / "result.txt").write_text(f"PASS: {old_code} -> {new_code}; task, note title and body survived in-place installation; bundled film poster rendered.\n")


try:
    main()
except Exception:
    try:
        shot("failure")
        (EVIDENCE / "failure.xml").write_bytes(ET.tostring(snapshot(), encoding="utf-8"))
    except Exception:
        pass
    raise
