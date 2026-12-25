# SCRIPTLOOKUP_OK: adapted from immich-picker-1x/tools/live_session.py + probe.yml frida setup (both read this session); emu-tool command/upload contract read this session
"""Live App Cloner clone session UNDER FRIDA — driven by hand, to capture the engine's C++ throw.

WHAT: the CI-runner side of a hand-driven emulator session for com.applisto.appclonez (the App
Cloner clone). The workflow (.github/workflows/live.yml) has ALREADY booted the rooted AVD,
installed the clone + a clone-target app, started frida-server, and spawned the clone under
`frida -f <pkg> -l hook/bypass-trace.js -l hook/capture_throw.js -o frida.out`. This script does
ONLY two things and NEVER taps by itself:
  1. drives the running app ONE adb action at a time from the `emu` tool (owner's no-blind-tap
     rule): polls {BOX}/trackers/static/emucmd.txt, runs `adb <args>`, uploads a screenshot +
     uiautomator xml + the command output to {BOX}/vol-upload/upload as emulive-<n>.{png,xml,txt}
     (exactly what the `emu` tool reads back from /mnt/HC_Volume_105518598/uploads).
  2. re-uploads frida.out to the box every few seconds as appclonez-frida.out, so the
     capture_throw.js `[CXX ...] THROW tinfo=... bt eng+<off>` lines are readable on the box in
     REAL TIME while hand-driving (logging-auto-upload rule — I read my own logs, no courier).

WHY: D-090 proved the pure no-op route dead; the 0x4e1f8e crash is a C++ exception the engine
throws via a DIRECT Java call (not through our invokeRecovered), so it must be NAMED at runtime.
Static naming fails (engine runtime-decrypts strings). Frida reads the decrypted name + backtrace.

GOOD RESULT: hand-drive onboarding -> pick the clone-target app -> Clone app -> "Read carefully"
OK -> clone-build; capture_throw.js logs a `[CXX ...] THROW tinfo=<class> ... eng+<off>` line
pinning the exact C++/Java exception + engine fn at 0x4e1f8e.

HOW TO TEST / STATUS: compile-only here; exercised by pushing a live/** branch (live.yml) and
hand-driving via `emu`, reading /mnt/HC_Volume_105518598/uploads/appclonez-frida.out. UNVERIFIED
until that run drives it.
"""
import os, shlex, subprocess, threading, time, urllib.request

BOX = os.environ.get("LIVE_BOX", "https://204-168-163-118.sslip.io")
FRIDA_OUT = "frida.out"


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True).stdout


def upload(path, name):
    subprocess.run(["curl", "-sf", "-m", "30", "-o", "/dev/null",
                    "-F", f"file=@{path};filename={name}", f"{BOX}/vol-upload/upload"])


def command():
    """The one pending action as (number, adb arguments) from the emu tool's command file."""
    try:
        with urllib.request.urlopen(f"{BOX}/trackers/static/emucmd.txt?t={time.time()}", timeout=10) as r:
            number, _, rest = r.read().decode().strip().partition(" ")
            return int(number), shlex.split(rest)
    except (OSError, ValueError):
        return 0, []


def answer(number, text):
    adb("wait-for-device")
    time.sleep(1.5)
    with open("s.png", "wb") as image:
        image.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    xml = ""
    for _ in range(4):  # a failed dump must never show the previous screen
        adb("shell", "rm", "-f", "/sdcard/s.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/s.xml")
        xml = adb("exec-out", "cat", "/sdcard/s.xml")
        if "<node" in xml:
            break
        time.sleep(1)
    for name, body in (("s.xml", xml), ("s.txt", text)):
        with open(name, "w") as f:
            f.write(body)
    for ext in ("png", "xml", "txt"):  # txt last: it tells the emu tool the answer is complete
        upload(f"s.{ext}", f"emulive-{number}.{ext}")


def tail_frida():
    """Every 5s push the whole frida.out to the box so the throw capture is readable live."""
    while True:
        time.sleep(5)
        if os.path.exists(FRIDA_OUT) and os.path.getsize(FRIDA_OUT):
            upload(FRIDA_OUT, "appclonez-frida.out")


def main():
    threading.Thread(target=tail_frida, daemon=True).start()
    last = command()[0]  # ignore anything left over from an earlier session
    adb("wait-for-device")
    print("READY, waiting for actions", flush=True)
    with open("ready.txt", "w") as f:
        f.write(f"baseline {last}\n")
    upload("ready.txt", "emulive-ready.txt")
    heard = time.time()
    while time.time() - heard < 900:
        number, args = command()
        if number <= last:
            time.sleep(1)
            continue
        last, heard = number, time.time()
        print(f"{time.strftime('%T')} adb {' '.join(args)}", flush=True)
        if args == ["quit"]:
            answer(number, "bye")
            break
        done = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120)
        answer(number, (done.stdout + done.stderr)[-20000:])


try:
    main()
finally:
    with open("live-logcat.txt", "w") as log:
        log.write(adb("logcat", "-d"))
    if os.path.exists(FRIDA_OUT):
        upload(FRIDA_OUT, "appclonez-frida.out")  # final flush
