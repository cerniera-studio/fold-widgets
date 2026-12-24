#!/usr/bin/env bash
# Opens Fold Widgets' settings and its widget previews in the four shapes of the Fold: the cover and
# the main screen, each upright and turned. The glass in dp, from Mechack's screenshots: cover about
# 411 x 960, main about 859 x 896. The emulator stops at 1920 px, so density is lowered to keep the dp.
set +e
PKG=com.fergusonconsultancy.foldwidgets
APK=$(ls app/build/outputs/apk/sideload/debug/*.apk | head -1)
for i in $(seq 1 30); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
sleep 30
adb install -r "$APK"
adb logcat -c
mkdir -p shots
# Every widget by its own painter over sample content, at the size matrix, and the picker's previews (22 Nov 2026)
adb shell am start -W -n $PKG/.SettingsActivity --es open matrix >/dev/null
for i in $(seq 1 240); do adb shell run-as $PKG ls files/matrix.done >/dev/null 2>&1 && break; sleep 2; done
for d in matrix previews showcase; do
  mkdir -p shots/$d
  for f in $(adb shell run-as $PKG ls files/$d 2>/dev/null | tr -d '\r'); do adb exec-out run-as $PKG cat files/$d/$f > shots/$d/$f; done
done
echo "words over words, past the glass or cut short: $(grep -c . shots/matrix/faults.txt)"; head -150 shots/matrix/faults.txt
echo "matrix: $(ls shots/matrix | wc -l) pictures, previews: $(ls shots/previews | wc -l)"

# Campata (19 Dec 2026): the real calendar. Ten days' leave begun two days ago, an evening past midnight and
# one declined three-day event go into a local calendar; the app then writes down what it reads.
CAL="content://com.android.calendar"; SYNC="caller_is_syncadapter=true&account_name=test&account_type=LOCAL"
adb shell "content insert --uri '$CAL/calendars?$SYNC' --bind account_name:s:test --bind account_type:s:LOCAL --bind name:s:test --bind calendar_displayName:s:Test --bind calendar_color:i:-12673942 --bind calendar_access_level:i:700 --bind ownerAccount:s:test --bind visible:i:1 --bind sync_events:i:1"
CID=$(adb shell "content query --uri $CAL/calendars --projection _id" | grep -o '_id=[0-9]*' | tail -1 | cut -d= -f2)
DAY=86400; T0=$(( $(date -u +%s) / DAY * DAY ))
event() {  # title start end allDay status
  adb shell "content insert --uri '$CAL/events?$SYNC' --bind calendar_id:i:$CID --bind title:s:'$1' --bind dtstart:l:${2}000 --bind dtend:l:${3}000 --bind allDay:i:$4 --bind eventTimezone:s:UTC --bind selfAttendeeStatus:i:${5:-1}"
}
adb shell settings put global auto_time_zone 0; adb shell cmd alarm set-timezone Europe/London 2>/dev/null || adb shell service call alarm 3 s16 Europe/London >/dev/null
event Leave $((T0 - 2*DAY)) $((T0 + 8*DAY)) 1
event Overnight $((T0 + DAY + 22*3600)) $((T0 + 2*DAY + 6*3600)) 0
event Declined $((T0 + 3*DAY)) $((T0 + 6*DAY)) 1 2
adb shell pm grant $PKG android.permission.READ_CALENDAR
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.SettingsActivity --es open real >/dev/null
for i in $(seq 1 30); do adb shell run-as $PKG ls files/real.done >/dev/null 2>&1 && break; sleep 2; done
mkdir -p shots/real
for f in real.txt agenda.png month.png; do adb exec-out run-as $PKG cat files/real/$f > shots/real/$f; done
cat shots/real/real.txt
REAL=0
grep -q "event Leave, day 3 of 10" shots/real/real.txt || { echo "::error::Campata: ten days' leave isn't read as day 3 of 10"; REAL=1; }
grep -q "month span $(date -u -d @$((T0 - 2*DAY)) +%Y%m%d)-$(date -u -d @$((T0 + 7*DAY)) +%Y%m%d)" shots/real/real.txt || { echo "::error::Campata: the month doesn't join the leave's first and last days"; REAL=1; }
grep -q "Until $(date -u -d @$((T0 + 2*DAY)) +%a) " shots/real/real.txt || { echo "::error::Campata: the overnight event doesn't name the day it ends"; REAL=1; }
grep -q "event Declined" shots/real/real.txt && { echo "::error::Campata: a declined event is shown"; REAL=1; }
[ "$(grep -c 'month span' shots/real/real.txt)" = 1 ] || { echo "::error::Campata: the month draws a declined span"; REAL=1; }
adb shell pm revoke $PKG android.permission.READ_CALENDAR
shot() { adb exec-out screencap -p > "shots/$1.png"; echo "shot $1"; }
open() { adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.SettingsActivity ${1:+--es open $1} >/dev/null; sleep 6; }
shape() {  # name WxH dpi
  adb shell wm density $3; adb shell wm size $2; sleep 4
  open; shot "$1-settings"
  adb shell input swipe 300 1500 300 300 300; sleep 0.6; adb shell input swipe 300 1500 300 300 300; sleep 1.5
  shot "$1-settings-lower"
  open location; sleep 1; shot "$1-location"
  open preview; shot "$1-preview"
  # The lower part of the preview, scrolled into view
  local sz=${2#*x}
  for n in 1 2 3 4; do adb shell input swipe 300 $((sz*4/5)) 300 $((sz/6)) 400; sleep 1.2; shot "$1-preview-$n"; done
}
shape 1-cover-portrait 823x1920 320
shape 2-cover-landscape 1920x823 320
shape 3-main-portrait 1503x1568 280
shape 4-main-landscape 1568x1503 280
adb shell wm size reset; adb shell wm density reset
adb logcat -d > logcat.txt
if grep -q "FATAL EXCEPTION" logcat.txt; then
  grep -A 40 "FATAL EXCEPTION" logcat.txt | grep -E "AndroidRuntime" | head -40 | sed 's/^.*AndroidRuntime: //' | while IFS= read -r line; do echo "::error::$line"; done
  exit 1
fi
grep "FoldWidgets" logcat.txt | grep -i " E " | head -20 | while IFS= read -r l; do echo "::warning::$l"; done
echo "::notice::Fold Widgets opened in every shape without a crash"
# Words over words or past the glass, in any size or orientation, is a fault; so is a cut word in the weather or the month (24 Dec 2026)
if [ ! -s shots/matrix/faults.txt ]; then echo "::error::The size test wrote no report"; exit 1; fi
if grep -E "OVER|OUTSIDE|DOTS|(weather|month|first-agenda).*: cut" shots/matrix/faults.txt; then echo "::error::Words collide or are cut: see above"; exit 1; fi
exit $REAL
