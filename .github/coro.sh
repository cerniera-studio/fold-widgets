#!/usr/bin/env bash
# Coro (23 Dec 2026): the real Cielo installed beside Fold Widgets, holding an invented day of broken rain
# for Harrogate. The weather widget, its dry gap and Momento's note must say word for word what Cielo's own
# page says. Three days: sure rain with a dry gap, likely rain, a chance of showers. The network is off, so
# neither app can fetch a real forecast over it. Cielo is removed again at the end. Runs after android16.sh,
# with the build it installed, on the emulator Cielo's own tests use: with -gpu swiftshader_indirect the
# emulator itself closes when Cielo's page opens.
PKG=com.fergusonconsultancy.foldwidgets
CIELO=com.fergusonconsultancy.cielo
BAD=0
fail() { echo "::error::Coro: $*"; BAD=1; }
curl -sfL -o Cielo.apk https://github.com/cerniera-studio/cielo/releases/latest/download/Cielo.apk || { fail "Cielo's build didn't download"; exit 1; }
adb install -r Cielo.apk >/dev/null || { fail "Cielo didn't install"; exit 1; }
adb shell svc wifi disable; adb shell svc data disable
mkdir -p shots/coro
# Not across the top of an hour: Cielo reads from the hour it fetched in, the widget from the hour it is
[ "$(adb shell date +%M | tr -d '\r')" -ge 54 ] && sleep 400

day() {  # name, hours from now as "from-to:chance,..."
  adb shell am force-stop $CIELO; adb shell am force-stop $PKG
  python3 - "$(adb shell date +%s | tr -d '\r')" "$2" > cielo-prefs.xml <<'PY'
import sys, json, datetime as d
from xml.sax.saxutils import escape
now = int(sys.argv[1]); t = d.datetime.fromtimestamp(now, d.timezone.utc)
day0 = t.replace(hour=0, minute=0, second=0, microsecond=0)
hours = [day0 + d.timedelta(hours=h - 24) for h in range(24 * 9)]
here = 24 + t.hour
ch = [5] * len(hours)
for part in sys.argv[2].split(','):
    span, pc = part.split(':'); a, b = span.split('-')
    for i in range(int(a), int(b) + 1): ch[here + i] = int(pc)
n = 9
f = {"timezone": "UTC", "utc_offset_seconds": 0, "fetched": now * 1000, "current_units": {"wind_speed_10m": "km/h"},
     "current": {"time": t.strftime("%Y-%m-%dT%H:%M"), "temperature_2m": 9.0, "weather_code": 3, "is_day": 1, "wind_speed_10m": 12.0},
     "hourly": {"time": [h.strftime("%Y-%m-%dT%H:%M") for h in hours], "temperature_2m": [9.0] * len(hours),
                "weather_code": [61 if c >= 50 else 3 for c in ch], "is_day": [1 if 8 <= h.hour < 16 else 0 for h in hours],
                "precipitation_probability": ch, "precipitation": [0.8 if c >= 50 else 0.0 for c in ch]},
     "daily": {"time": [(day0 + d.timedelta(days=i - 1)).strftime("%Y-%m-%d") for i in range(n)],
               "temperature_2m_max": [11.0] * n, "temperature_2m_min": [4.0] * n, "weather_code": [3] * n,
               "precipitation_probability_max": [80] * n, "wind_speed_10m_max": [20.0] * n}}
place = {"id": "54.000,-1.540", "name": "Harrogate", "detail": "England", "lat": 54.0, "lon": -1.54, "here": False}
q = {'"': "&quot;"}
print("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>"
      f"<string name=\"places\">{escape(json.dumps([place]), q)}</string>"
      f"<string name=\"f_54.000,-1.540\">{escape(json.dumps(f), q)}</string></map>")
PY
  adb push cielo-prefs.xml /data/local/tmp/cielo-prefs.xml >/dev/null
  adb shell "run-as $CIELO mkdir -p shared_prefs; cat /data/local/tmp/cielo-prefs.xml | run-as $CIELO sh -c 'cat > shared_prefs/cielo.xml'"
  # Closed again now the day is in place (24 Dec 2026): a widget can wake Cielo while it is being written, and Cielo
  # then goes on saying the day before's rain from memory. Two runs failed on it and passed when run again
  adb shell am force-stop $CIELO; adb shell am force-stop $PKG
  # What the widgets say
  # Again if Cielo didn't answer in time on a slow emulator: the widgets then hold the day before's words
  for try in 1 2 3; do
    adb shell am force-stop $PKG; adb shell run-as $PKG rm -f files/coro.done
    adb shell am start -W -n $PKG/.SettingsActivity --es open coro >/dev/null
    for i in $(seq 1 30); do adb shell run-as $PKG ls files/coro.done >/dev/null 2>&1 && break; sleep 2; done
    adb exec-out run-as $PKG cat files/coro/coro.txt > shots/coro/$1-coro.txt; grep -q "^synced true" shots/coro/$1-coro.txt && break
    echo "$1, try $try: $(head -1 shots/coro/$1-coro.txt)"
  done
  for f in weather.png weather-main.png; do adb exec-out run-as $PKG cat files/coro/$f > shots/coro/$1-$f; done
  # What Cielo's own page says
  adb shell am start -W -n $CIELO/.MainActivity >/dev/null; sleep 8
  for t in 1 2 3 4; do
    adb shell rm -f /sdcard/ui.xml; timeout 30 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb shell cat /sdcard/ui.xml > shots/coro/$1-cielo.xml; grep -q Harrogate shots/coro/$1-cielo.xml && break; sleep 4
  done
  adb exec-out screencap -p > shots/coro/$1-cielo.png
  adb shell am force-stop $CIELO
  local w g m; w=$(sed -n 's/^widget //p' shots/coro/$1-coro.txt); g=$(sed -n 's/^gap //p' shots/coro/$1-coro.txt); m=$(sed -n 's/^momento //p' shots/coro/$1-coro.txt)
  echo "::notice::Coro, $1: widget \"$w\", gap \"$g\", Momento \"$m\""
  grep -q "^place Harrogate" shots/coro/$1-coro.txt || fail "$1: the forecast isn't Cielo's"
  case "$w" in "$3"*) ;; *) fail "$1: expected \"$3 …\", the widget says \"$w\"";; esac
  [ "$m" = "$w" ] || fail "$1: Momento says \"$m\", the widget \"$w\""
  grep -qF "$w. " shots/coro/$1-cielo.xml || fail "$1: Cielo doesn't say \"$w\""
  if [ "$4" = gap ]; then grep -qF "$g. " shots/coro/$1-cielo.xml || fail "$1: Cielo doesn't say \"$g\""
  else [ "$g" = null ] || fail "$1: a dry gap is named (\"$g\") where there is none"; fi
}
day sure "1-2:80,7-8:70" "Rain from" gap
day likely "2-5:60" "Rain likely from"
day chance "3-4:45" "A chance of showers around"

adb shell svc wifi enable; adb shell svc data enable
adb uninstall $CIELO >/dev/null
adb shell am force-stop $PKG; adb shell pm clear $PKG >/dev/null
exit $BAD
