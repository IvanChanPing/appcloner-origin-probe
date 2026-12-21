#!/usr/bin/env bash
# Drive the App Cloner reconstructed clone through a REAL clone-build on a native
# x86_64 AVD (NO Frida, NO translator). Resolution-independent: finds UI nodes by
# text / content-desc via uiautomator, screenshots + dumps the tree at every waypoint
# so the artifact shows exactly what was on screen. Captures whether the clone-build
# completes or aborts (SIGABRT / tombstone / AppCloner-CRASH file).
set -x
PKG="${1:-com.applisto.appclonez}"
OUT=art; mkdir -p "$OUT"
AD="adb"

shot(){ # $1 label
  $AD shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  $AD pull /sdcard/u.xml "$OUT/$1.xml" >/dev/null 2>&1
  $AD exec-out screencap -p > "$OUT/$1.png" 2>/dev/null
  echo "[shot] $1"
}

find_center(){ # $1 regex -> "cx cy" (first text/content-desc match), else empty
  $AD shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  $AD pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  python3 - "$1" <<'PY'
import sys,re,xml.etree.ElementTree as ET
rx=re.compile(sys.argv[1], re.I)
try: root=ET.parse('/tmp/u.xml').getroot()
except Exception: sys.exit(0)
best=None
for n in root.iter('node'):
    if rx.search(n.get('text','') or '') or rx.search(n.get('content-desc','') or ''):
        m=re.findall(r'-?\d+', n.get('bounds',''))
        if len(m)!=4: continue
        x1,y1,x2,y2=map(int,m); c=((x1+x2)//2,(y1+y2)//2)
        if n.get('clickable','')=='true':
            print(c[0],c[1]); break      # prefer an actual clickable node (the button, not body text)
        if best is None: best=c
else:
    if best: print(best[0],best[1])
PY
}

tap_match(){ # $1 regex $2 label  (polls up to ~20s for the node)
  local c=""; for i in $(seq 1 20); do c=$(find_center "$1"); [ -n "$c" ] && break; sleep 1; done
  if [ -n "$c" ]; then echo "[tap] $2 -> $c"; $AD shell input tap $c; sleep 2
  else echo "[MISS] $2 ($1)"; fi
}

wait_pkg(){ local p; for i in $(seq 1 30); do p=$($AD shell pidof "$PKG"|tr -d '\r'); [ -n "$p" ] && { echo "pid=$p"; return; }; sleep 1; done; echo "pid=NONE"; }

$AD shell am force-stop "$PKG" || true
$AD logcat -c || true
( $AD logcat -v time > "$OUT/logcat.txt" 2>&1 & echo $! > /tmp/lc.pid )
# [acz-ftrace] capture SIGNAL generation (signal_generate logs sender comm/pid -> target+sig; syscalls/ tracepoints are absent on this kernel)
$AD shell 'T=/sys/kernel/tracing; mount -t tracefs nodev $T 2>/dev/null; [ -d $T/events ] || T=/sys/kernel/debug/tracing; echo 0 > $T/tracing_on 2>/dev/null; : > $T/trace 2>/dev/null; for E in signal/signal_generate signal/signal_deliver sched/sched_process_exit; do echo 1 > $T/events/$E/enable 2>/dev/null && echo "en:$E"; done; echo 1 > $T/tracing_on 2>/dev/null; echo "tracefs=$T"; echo "--- event groups ---"; ls $T/events 2>/dev/null; echo "--- strace? ---"; command -v strace || ls /system/bin/strace 2>/dev/null || echo no-strace' 2>&1 | tee "$OUT/ftrace-setup.txt"

echo "===== installed launchable apps (clone targets) ====="
$AD shell cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null | grep -oE '[a-zA-Z0-9_.]+/[a-zA-Z0-9_.]+' | sort -u | tee "$OUT/launchers.txt" | head -40

$AD shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 \
  || $AD shell am start -n "$PKG/com.applisto.appcloner.activity.StartActivity"
wait_pkg; sleep 5; shot 01-launch
# [acz-ftrace] dump kill-syscall trace (startup SIGKILL has fired by here) + AM exit-info
$AD shell 'for T in /sys/kernel/tracing /sys/kernel/debug/tracing; do [ -r $T/trace ] && { cat $T/trace; break; }; done' > "$OUT/ftrace_kill.txt" 2>&1
$AD shell "dumpsys activity exit-info $PKG" > "$OUT/exitinfo.txt" 2>&1
grep -E "kill|tgkill|appclonez|signal" "$OUT/ftrace_kill.txt" | tail -40 || true

# ---- onboarding: terms + intro slides ----
# Terms-of-Use gate (the Play image shows a real "I agree" gate): tap the located agree button
# repeatedly until it is gone (past Terms). Robust to render timing and a re-shown Terms screen.
for a in $(seq 1 12); do
  c=$(find_center '^i agree$|^agree$|^accept$|^i understand$')
  [ -z "$c" ] && break
  echo "[agree-tap $a] $c"; $AD shell input tap $c; sleep 2
done
shot 02-agree
for i in 1 2 3 4 5 6 7; do
  f=$(find_center 'finish|done|get started|start using|let.?s go|got it')
  if [ -n "$f" ]; then echo "[finish] $f"; $AD shell input tap $f; sleep 2; break; fi
  n=$(find_center '^next$|skip')
  if [ -n "$n" ]; then $AD shell input tap $n; sleep 1; else $AD shell input swipe 900 1100 150 1100 250; sleep 1; fi
done
shot 03-postonboard
wait_pkg; sleep 2; shot 04-main

# ---- App Cloner first-run SHOWCASE: a spotlight highlights each bottom-nav tab and only advances
#      when the HIGHLIGHTED target itself is tapped (dimmed-area taps are ignored -- proven run 3:
#      7 center taps at 160,300 did nothing). Walk it by tapping each bottom-nav target L->R, twice. ----
for pass in 1 2; do for xy in "26 612" "81 612" "134 612" "187 612" "240 612" "293 612"; do $AD shell input tap $xy; sleep 1; done; done
sleep 1; shot 04b-postcoach

# ---- open installed-apps list via bottom-nav "Apps" (= Clone installed apps.), then pick an app ----
$AD shell input tap 81 612; sleep 2; shot 06-applist
# pick a lightweight known AVD app (fallback chain); logs show the real list if all miss
tap_match 'native map|calculator|webview|clock|files|contacts|browser|calendar|camera|deskclock|messaging|gallery|chrome|maps' 07-pickapp
sleep 2; shot 08-clonesettings
# ---- the clone-settings screen has its OWN first-run tap-target showcase (spotlight on "Clone
#      number" etc.) that eats the FAB tap. Walk it by tapping each settings-row target top->bottom,
#      then tap the real "Clone app" FAB (bounds [234,556][290,612], center 262,584). ----
#      Its targets go: Clone number(340) -> Cloning mode(410) -> Native hooks(470) -> Name&icon(528)
#      -> Cloning options(585) -> [scroll up] Enable anti-detect(250) -> Clone app FAB(262,584, "Tap
#      this button to start cloning"). Walk every target TWICE (covers a <=14-step tour), ending on the
#      FAB so that once the tour is exhausted the FAB tap actually starts the clone.
for pass in 1 2; do for xy in "140 340" "140 410" "140 470" "140 528" "140 585" "140 250" "262 584"; do $AD shell input tap $xy; sleep 1; done; done
shot 08b-postcoach2
# ---- T07: snapshot installed 3rd-party packages BEFORE the clone so a produced clone shows as a NEW pkg ----
BEFORE=$($AD shell pm list packages -3 2>/dev/null | tr -d '\r' | sort); echo "[T07] pre-clone 3p packages:"; echo "$BEFORE"
# ---- Clone app FAB (content-desc "Clone app"); tap once more explicitly in case the tour ate one ----
tap_match 'clone app' 09-clonefab
$AD shell input tap 262 584; sleep 2
sleep 3; shot 10-readcarefully
# ---- "Read this carefully" clone-confirm dialog -> OK starts the clone-build. uiautomator dumps the
#      activity BENEATH this dialog (OK/Cancel not in the tree), so tap OK by COORDINATE: it is the
#      blue button bottom-RIGHT at ~243,600 (Cancel is left ~148,600 -- must NOT hit that). ----
tap_match '^ok$' 11-ok
$AD shell input tap 243 600; sleep 2; echo "[tap] 11-ok-coord 243 600 (dialog OK)"
sleep 4; shot 12-cloning
# ---- simpleperf: WHERE does the clone-build spend its native CPU? sample main thread during the burst ----
PID_CB=$($AD shell pidof "$PKG"|tr -d '\r')
SPBIN=""; for c in /system/bin/simpleperf /apex/com.android.art/bin/simpleperf /apex/com.android.runtime/bin/simpleperf; do if $AD shell "su 0 ls $c" >/dev/null 2>&1; then SPBIN=$c; break; fi; done
echo "[simpleperf] bin=$SPBIN pid=$PID_CB"
if [ -n "$SPBIN" ] && [ -n "$PID_CB" ]; then
  $AD shell "su 0 sh -c 'setprop security.perf_harden 0'" 2>/dev/null
  $AD shell "su 0 $SPBIN list" > "$OUT/sp_events.txt" 2>&1   # which events the AVD supports (hw cpu-cycles is absent on emulators)
  # run20 got 0 samples: default hw cpu-cycles can't open without a PMU on the AVD. Use software cpu-clock
  # (hrtimer-based, always works). Verified: AOSP simpleperf docs + issuetracker 202719335 + perf_event_open(2).
  ( $AD shell "su 0 $SPBIN record -e cpu-clock -p $PID_CB -g -f 1000 --duration 85 -o /data/local/tmp/perf.data" >"$OUT/sp_record.txt" 2>&1 & )
  echo "[simpleperf] record started (85s, bg, -e cpu-clock, all threads of pid)"
fi

# ---- let the clone-BUILD run; watch for success UI or process death ----
RESULT="INCONCLUSIVE"
# PROVEN (run 12 ANR trace): the clone-build runs the native engine (AppClonerNative.mn -> libac_engine.so)
# synchronously ON THE MAIN THREAD (tid=1 state=R), so on the slow x86 emulator it blocks far past 5s ->
# recurring ANR, and uiautomator dump HANGS during an ANR. So poll WITHOUT uiautomator: tap the ANR "Wait"
# button position (160,381) blindly each cycle to keep the clone-build running, and watch for the produced
# cloned APK (definitive success). The main thread IS progressing (CPU climbing), so be patient (~10 min).
for i in $(seq 1 90); do
  p=$($AD shell pidof "$PKG"|tr -d '\r')
  echo "clone-poll $i pid=$p"
  if [ -z "$p" ]; then RESULT="PROCESS_DIED"; break; fi
  $AD shell input tap 160 381      # "Wait" on any ANR dialog so the clone-build keeps going
  # T07 (iii) self-destruct fired? (ACZ ledger shim present in this build) -> terminal
  if $AD logcat -d 2>/dev/null | grep -qaE 'ACZEXIT .*engine exit\(\) requested|ACZSPAWN .*selfdestruct-thread'; then RESULT="SELF_DESTRUCT"; break; fi
  # T07 (i) a NEW 3rd-party package == a produced+installed clone (authoritative positive, replaces the loose grep)
  NOW=$($AD shell pm list packages -3 2>/dev/null | tr -d '\r' | sort)
  NEW=$(comm -13 <(printf '%s\n' "$BEFORE") <(printf '%s\n' "$NOW"))
  if [ -n "$NEW" ]; then echo "NEW_PKG=$NEW"; NP=$(printf '%s' "$NEW"|head -1|sed 's/^package://'); $AD shell pm path "$NP"; RESULT="CLONE_INSTALLED"; break; fi
  # T07 also honor a produced output APK on disk
  CA=$($AD shell 'ls /storage/emulated/0/AppCloner/*.apk /sdcard/AppCloner/*.apk 2>/dev/null' | tr -d '\r')
  if [ -n "$CA" ]; then echo "CLONED_APK=$CA"; RESULT="CLONE_INSTALLED"; break; fi
  sleep 10
done
# T07 (ii) still inconclusive but process alive + ANR in logcat -> main-thread spin, not a produced clone
if [ "$RESULT" = "INCONCLUSIVE" ] && [ -n "$($AD shell pidof "$PKG"|tr -d '\r')" ]; then
  if $AD logcat -d 2>/dev/null | grep -qaE "ANR in $PKG|Input dispatching timed out.*$PKG"; then RESULT="SPIN_ANR"; fi
fi
echo "CLONE_RESULT=$RESULT" | tee "$OUT/result.txt"
shot 13-final

# ---- capture evidence ----
sleep 2; kill "$(cat /tmp/lc.pid)" 2>/dev/null || true
echo "===== EXIT-INFO ====="; $AD shell dumpsys activity exit-info "$PKG" 2>/dev/null | head -80 | tee "$OUT/exitinfo.txt"
echo "===== FATAL / ABORT lines ====="; grep -aE 'FATAL|Abort message|CHECK failed|libndk|Runtime abort|SIGABRT|appclonez|DEBUG|tombstone' "$OUT/logcat.txt" | tail -120 | tee "$OUT/crash.txt"
echo "===== AppCloner-CRASH files ====="; $AD shell 'ls -la /sdcard/Download/AppCloner-CRASH-* 2>/dev/null'; $AD shell 'cat /sdcard/Download/AppCloner-CRASH-* 2>/dev/null' | tee "$OUT/appcloner-crash.txt"
echo "===== cloned output / packages ====="; $AD shell 'ls -la /sdcard/Download/*.apk /sdcard/AppCloner/ /storage/emulated/0/AppCloner/ 2>/dev/null'; $AD shell pm list packages | grep -iE 'clone|applisto' | tee "$OUT/pkgs.txt"
$AD shell "su 0 sh -c 'cat /data/tombstones/tombstone_* 2>/dev/null'" > "$OUT/tombstone.txt" 2>/dev/null || true
$AD pull /data/tombstones "$OUT/tombstones" 2>/dev/null || true
wc -l "$OUT/tombstone.txt" 2>/dev/null || true
# ---- if the clone-build hung (ANR), force a thread dump (SIGQUIT -> ART writes all thread stacks to
#      /data/anr/) so the MAIN-thread stack shows exactly WHERE the clone-build is blocked. ----
echo "===== ANR THREAD DUMP (main-thread stack = where clone-build hangs) ====="
P=$($AD shell pidof "$PKG"|tr -d '\r')
# ---- KERNEL block-reason of the stalled clone: CPU-burning vs I/O vs lock/child-wait? (added 2026-12-16) ----
if [ -n "$P" ]; then
  cat > "$OUT/pcap.sh" <<'RCAP'
P=$1
# PER-THREAD STATE + CPU TIMELINE: 6 rounds x ~3s. State/utime/stime parsed via awk after the LAST ") "
# so a comm with spaces (e.g. "Signal Catcher") does NOT shift fields (run20 showed bogus "Catcher)" states).
# Running(R) with GROWING utime = busy work; Sleeping(S)/wchan!=0 = actually waiting; flat utime = no progress.
for round in 1 2 3 4 5 6; do
  echo "===== round $round t=$(date +%s) ====="
  for t in /proc/$P/task/*; do tid=${t##*/}
    st=$(cat $t/stat 2>/dev/null); [ -z "$st" ] && continue
    echo "$st" | awk -v tid=$tid '{p=index($0,") ");r=substr($0,p+2);split(r,a," ");printf "tid=%s state=%s utime=%s stime=%s",tid,a[1],a[12],a[13]}'
    echo " comm=$(cat $t/comm 2>/dev/null) wchan=$(cat $t/wchan 2>/dev/null) syscall=$(cat $t/syscall 2>/dev/null)"
  done
  sleep 3
done
echo "== deepest kernel stacks per thread =="
for t in /proc/$P/task/*; do tid=${t##*/}; [ -r $t/stat ] || continue; echo "--- tid=$tid comm=$(cat $t/comm 2>/dev/null) ---"; head -12 $t/stack 2>/dev/null; done
echo "== children/dex2oat =="; ps -A -o PID,PPID,RSS,NAME 2>/dev/null | grep -iE "dex2oat|applisto|appcloner" | grep -v grep
echo "== clone fs (growth) =="; ls -laR /data/data/com.applisto.appclonez/cache /data/data/com.applisto.appclonez/files /storage/emulated/0/AppCloner /sdcard/AppCloner 2>/dev/null
RCAP
  $AD push "$OUT/pcap.sh" /data/local/tmp/pcap.sh >/dev/null 2>&1
  echo "===== /proc BLOCK-REASON (pid=$P, while stalled) ====="
  $AD shell "su 0 sh /data/local/tmp/pcap.sh $P" 2>/dev/null | tee "$OUT/proc_block.txt" | head -90
fi
if [ -n "$P" ]; then $AD shell "su 0 kill -3 $P" 2>/dev/null || $AD shell "kill -3 $P" 2>/dev/null; sleep 4; fi
$AD shell "su 0 sh -c 'cat /data/anr/* 2>/dev/null'" > "$OUT/anr_traces.txt" 2>/dev/null || true
$AD pull /data/anr "$OUT/anr" 2>/dev/null || true
echo "anr_traces lines: $(wc -l < "$OUT/anr_traces.txt" 2>/dev/null)"
echo "--- main thread + appcloner frames ---"
awk '/\"main\"/{m=1} m{print} /^$/{if(m)m=0}' "$OUT/anr_traces.txt" 2>/dev/null | head -50 | tee "$OUT/anr_main.txt"
grep -aE 'at com.applisto|at applisto|libac_engine|librecovered|Native method|held by|waiting to lock' "$OUT/anr_traces.txt" 2>/dev/null | head -40 | tee -a "$OUT/anr_main.txt"
echo "===== simpleperf: hot DSO/symbol during clone-build (stripped -> offsets in perf.data) ====="
if [ -n "$SPBIN" ]; then
  $AD shell "su 0 $SPBIN report -i /data/local/tmp/perf.data --sort tid,comm,dso,symbol -n --percent-limit 0.3" 2>&1 | tee "$OUT/sp_report.txt" | head -90
  $AD shell "su 0 $SPBIN report -i /data/local/tmp/perf.data --sort dso,symbol -n --percent-limit 0.3" 2>&1 | tee -a "$OUT/sp_report.txt" | head -40
  $AD pull /data/local/tmp/perf.data "$OUT/perf.data" 2>/dev/null
  ls -l "$OUT/perf.data" 2>/dev/null
fi
echo "===== DONE result=$RESULT ====="
