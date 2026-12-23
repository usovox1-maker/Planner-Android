#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
case "$1" in
    cover) resolution=1080x2520 ;;
    unfolded) resolution=1968x2184 ;;
    *) exit 2 ;;
esac
adb shell wm size "$resolution"
adb shell wm density 420
adb shell wm size
adb shell wm density
mkdir -p screenshots
adb shell rm -rf /sdcard/Download/planner-tests
status=0
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.expectedResolution="$resolution" || status=$?
adb pull /sdcard/Download/planner-tests screenshots/ || true
# The instrumentation runner uninstalls the tested package after completing.
# Reinstall the same debug APK before capturing the visual matrix.
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell wm size "$resolution"
adb shell wm density 420
adb shell wm size
adb shell wm density
# The app intentionally ignores the system theme/font scale. Set the actual app
# preferences on this disposable debug emulator, then restart before each capture.
set_appearance() {
    local theme="$1" scale="$2"
    adb shell am force-stop ru.planner.android
    adb shell "run-as ru.planner.android mkdir -p shared_prefs"
    adb shell "run-as ru.planner.android rm -f shared_prefs/appearance.xml.bak"
    printf '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="theme">%s</string><int name="scale" value="%s" /></map>\n' "$theme" "$scale" |
        adb shell "run-as ru.planner.android sh -c 'cat > shared_prefs/appearance.xml'"
    adb shell am start -n ru.planner.android/ru.planner.standalone.MainActivity
    for attempt in $(seq 1 15); do
        adb shell uiautomator dump /sdcard/planner-window.xml >/dev/null 2>&1 || true
        if adb shell cat /sdcard/planner-window.xml 2>/dev/null | grep -q 'Планировщик'; then return; fi
        sleep 1
    done
    echo "Planner did not render for $theme $scale%" >&2
    return 1
}
for scale in 50 75 100 125 150; do
    for theme in light dark; do
        set_appearance "$theme" "$scale"
        adb exec-out screencap -p > "screenshots/$1-$scale-$theme.png"
    done
done
# Capture every primary section at the normal app font scale, in both app themes.
for theme in light dark; do
    set_appearance "$theme" 100
    for label in План Покупки Заметки Рецепты Ещё; do
        adb shell uiautomator dump /sdcard/planner-window.xml >/dev/null
        adb pull /sdcard/planner-window.xml screenshots/window.xml >/dev/null
        xy=$(python3 - "$label" <<'PYXML'
import sys,re,xml.etree.ElementTree as ET
label=sys.argv[1]
matches=[]
for node in ET.parse("screenshots/window.xml").iter("node"):
    if label in (node.get("text"),node.get("content-desc")):
        nums=list(map(int,re.findall(r"\d+",node.get("bounds",""))))
        if len(nums)==4: matches.append(nums)
if not matches: raise SystemExit(f"Navigation label not found: {label}")
x,y,r,b=max(matches,key=lambda v:v[3])
print((x+r)//2,(y+b)//2)
PYXML
)
        adb shell input tap $xy
        if [[ "$label" == "Рецепты" ]]; then
            # A first launch imports local photo files in the background. Wait for completion
            # and a rendered, accessible main photo, not merely for the screen title.
            photo_xy=""
            for attempt in $(seq 1 25); do
                if adb shell "run-as ru.planner.android cat shared_prefs/chester_catalog.xml" 2>/dev/null | grep -q 'name="bundled_photos_v1" value="true"'; then
                    adb shell uiautomator dump /sdcard/planner-window.xml >/dev/null
                    adb pull /sdcard/planner-window.xml screenshots/window.xml >/dev/null
                    photo_xy=$(python3 - <<'PYPHOTO'
import re, xml.etree.ElementTree as ET
for node in ET.parse("screenshots/window.xml").iter("node"):
    if "Главное фото:" not in node.get("content-desc", ""):
        continue
    bounds = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
    if len(bounds) == 4 and bounds[2] > bounds[0] and bounds[3] > bounds[1]:
        x, y, r, b = bounds
        print((x+r)//2, (y+b)//2)
        break
PYPHOTO
)
                    if [[ -n "$photo_xy" ]]; then break; fi
                fi
                sleep 2
            done
            if [[ -z "$photo_xy" ]]; then
                echo "No rendered Chester main photo after catalogue import ($theme)" >&2
                exit 1
            fi
            adb exec-out screencap -p > "screenshots/$1-section-$label-$theme.png"
            adb shell input tap $photo_xy
            detail_ready=0
            for attempt in $(seq 1 15); do
                adb shell uiautomator dump /sdcard/planner-window.xml >/dev/null
                if adb shell cat /sdcard/planner-window.xml | grep -q 'Фото рецепта'; then
                    detail_ready=1
                    break
                fi
                sleep 1
            done
            if [[ "$detail_ready" != 1 ]]; then
                echo "Recipe detail photo did not render ($theme)" >&2
                exit 1
            fi
            adb exec-out screencap -p > "screenshots/$1-recipe-detail-$theme.png"
            adb shell input keyevent 4
        else
            sleep 2
            adb exec-out screencap -p > "screenshots/$1-section-$label-$theme.png"
        fi
    done
    # The More menu is the last primary destination. Capture the real movie catalogue in both themes.
    adb shell uiautomator dump /sdcard/planner-window.xml >/dev/null
    adb pull /sdcard/planner-window.xml screenshots/window.xml >/dev/null
    film_xy=$(python3 - <<'PYFILM'
import re, xml.etree.ElementTree as ET
for node in ET.parse("screenshots/window.xml").iter("node"):
    if "Фильмы" in (node.get("text"), node.get("content-desc")):
        x, y, r, b = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x+r)//2, (y+b)//2)
        break
else: raise SystemExit("Missing Films menu entry")
PYFILM
)
    adb shell input tap $film_xy
    poster_ready=0
    for attempt in $(seq 1 20); do
        adb shell uiautomator dump /sdcard/planner-window.xml >/dev/null
        if adb shell cat /sdcard/planner-window.xml | grep -q 'Постер фильма'; then
            poster_ready=1
            break
        fi
        sleep 1
    done
    test "$poster_ready" = 1
    adb exec-out screencap -p > "screenshots/$1-movies-$theme.png"
done
set_appearance light 100
# Prove physical screenshot dimensions instead of assuming wm overrides took effect.
python3 - "$resolution" <<'PYSIZE'
import pathlib,struct,sys
expected=tuple(map(int,sys.argv[1].split("x")))
for p in pathlib.Path("screenshots").glob("*.png"):
    with p.open("rb") as f:
        header=f.read(24)
    size=struct.unpack(">II",header[16:24])
    print(f"{p.name}: {size[0]}x{size[1]}")
    if size!=expected: raise SystemExit(f"Unexpected physical screenshot size {size}; expected {expected}")
PYSIZE
adb shell wm size reset
adb shell wm density reset
adb shell settings put system font_scale 1.0
exit "$status"
