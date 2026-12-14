"""Purpose: observe App Cloner's real manager UI and retained-data upgrade.
Invocation: exit-trace.yml with ui_flow=true; Python 3.11 and installed ADB.
Contract: UI Automator supplies current selectors/bounds. Settings UI establishes
an offline guest before installation; network readbacks gate every app launch.
Only ordinary taps change app setup; install -r retains app data. Empty actions
capture inspection evidence only. No cloned-output or ARM64 success is inferred
from this x86 test.
Verification: syntax/CLI/XML contract checks locally; actual CI results belong
to artifacts/summary.json, screens, UI trees, command records and logcat.
"""

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import traceback
import urllib.request
import xml.etree.ElementTree as ET


# Three observed startup windows (StartActivity, MainActivity, onboarding) may
# each overlap AOSP dump's ten-second idle budget. Null roots are transitional
# within this window; successful dump publication is still required before use.
UI_TRANSITION_WINDOW_SECONDS = 30
SETTINGS_PACKAGE = "com.android.settings"


def select_control(tree, selector, package, allow_absent=False):
    """Purpose: resolve one exact visible control from an observed hierarchy.
    Invocation: each requested tap after a fresh snapshot. Contract: all supplied
    exact attributes must match one enabled node in its owner, followed by a
    clickable node/ancestor. Combine text/resource-id/content-desc as with
    UiAutomator BySelector; never choose the first of several matches.
    Default to the app; only explicit canonical permission allow/deny resource
    IDs select the Google permission controller observed on the CI image.
    No permission choice is implicit and no other system control is admitted.
    Explicit tap-visible=true instead taps the selected app node's own bounds,
    matching UiObject2.click for an enabled selected tab under a coachmark.
    It never selects system controls or changes the default clickable rule.
    Only allow_absent returns None for zero matches during a bounded wait;
    ambiguous or malformed controls still fail before any tap.
    Verification: captured startup, terms and notification permission XML
    plus the Home/Apps coachmarks exercise admission and wrong-owner/ambiguity
    gates. The Apps navigation tab combines its description and resource ID.
    Visual: the highlighted Home tab is bottom-left; its selected underlying
    node is not clickable. Explicit taps use its current bounds; the following
    screenshot establishes the actual overlay response. Apps is the grid icon
    immediately to its right; the Home card's separate Apps control lacks that
    navigation tab's resource ID.
    """
    if not isinstance(selector, dict):
        raise ValueError("A tap requires an exact selector object")
    tap_visible = selector.get("tap-visible", False)
    if "tap-visible" in selector and tap_visible is not True:
        raise ValueError("tap-visible must be explicitly true")
    selector = {key: value for key, value in selector.items() if key != "tap-visible"}
    if not selector or not set(selector) <= {"text", "resource-id", "content-desc"}:
        raise ValueError("A tap requires supported exact selector attributes")
    if any(not isinstance(value, str) or not value for value in selector.values()):
        raise ValueError("Selector values must be nonempty strings")
    control_package = package
    if selector.get("resource-id") in {
        "com.android.permissioncontroller:id/permission_allow_button",
        "com.android.permissioncontroller:id/permission_deny_button",
    }:
        control_package = "com.google.android.permissioncontroller"
    if tap_visible and control_package != package:
        raise ValueError("Visible-target taps are restricted to the app")
    parents = {child: parent for parent in tree.iter() for child in parent}
    matches = [node for node in tree.iter("node")
               if all(node.get(key) == value for key, value in selector.items())
               and node.get("enabled") == "true" and node.get("package") == control_package]
    if not matches and allow_absent:
        return None
    if len(matches) != 1:
        raise ValueError(f"Expected one enabled control for {selector}; got {len(matches)}")
    node = matches[0]
    if not tap_visible:
        while node.get("clickable") != "true" and node in parents:
            node = parents[node]
        if node.get("clickable") != "true" or node.get("package") != control_package:
            raise ValueError("Selected element has no clickable matching owner")
    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if not bounds:
        raise ValueError("Control bounds are missing")
    left, top, right, bottom = map(int, bounds.groups())
    if right <= left or bottom <= top:
        raise ValueError("Control has no visible area")
    return (left + right) // 2, (top + bottom) // 2


def select_settings_toggle(tree, label, allow_absent=False):
    """Purpose: bind an offline setup tap to its labelled Settings switch.
    Invocation: Diagnostic.set_offline only, outside the app action list.
    Contract: one enabled Settings row, one checkable descendant and an explicit
    Boolean state; reuse select_control for its actual clickable bounds. A title
    without a switch is not a toggle. Never broaden app/permission selectors.
    Verification: owner, duplicate, malformed-state and unchanged app gates in
    the host suite; actual Settings screenshots belong to the CI capture.
    Visual: the Airplane mode row and the Use Wi-Fi switch in Android Settings.
    """
    if label not in {"Airplane mode", "Use Wi\u2011Fi"}:
        raise ValueError("Only the two offline Settings toggles are admitted")
    parents = {child: parent for parent in tree.iter() for child in parent}
    candidates = []
    for node in tree.iter("node"):
        if (node.get("text") != label or node.get("package") != SETTINGS_PACKAGE
                or node.get("enabled") != "true"):
            continue
        row = node
        while row.get("package") == SETTINGS_PACKAGE:
            switches = [child for child in row.iter("node")
                        if child.get("checkable") == "true"
                        and child.get("package") == SETTINGS_PACKAGE]
            if row.get("clickable") == "true" and switches:
                if (len(switches) != 1 or row.get("enabled") != "true"
                        or switches[0].get("enabled") != "true"
                        or switches[0].get("checked") not in {"true", "false"}):
                    raise ValueError("Settings toggle has ambiguous or invalid state")
                candidates.append((switches[0].get("checked") == "true",
                                   select_control(row, {"text": label}, SETTINGS_PACKAGE)))
                break
            if row not in parents:
                break
            row = parents[row]
    if not candidates and allow_absent:
        return None
    if len(candidates) != 1:
        raise ValueError(f"Expected one labelled Settings toggle for {label}")
    return candidates[0]


def save_summary(directory, summary):
    """Purpose: retain the latest complete failure report before more capture.
    Invocation: main's finally block, one writer in its fresh artifact directory.
    Contract: standard same-directory temporary file, JSON write/flush/file sync,
    replace and directory sync on the Linux CI filesystem. A pre-replace failure
    leaves its pending file and any prior report intact; no cleanup or replay.
    Pending names are ordinary files included by the existing artifact upload.
    A directory-sync error propagates without claiming rollback or durability.
    Verification: real temporary-directory publication and failed-replace case;
    worker/machine loss and remote artifact-upload durability are not simulated.
    """
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=directory,
                                     prefix="summary-pending-", delete=False) as pending:
        json.dump(summary, pending, indent=2)
        pending.write("\n")
        pending.flush()
        os.fsync(pending.fileno())
    os.replace(pending.name, directory / "summary.json")
    descriptor = os.open(directory, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(descriptor)
    finally:
        os.close(descriptor)


class Diagnostic:
    """Purpose: retain each command and UI observation under one CI artifact.
    Invocation: main only. Contract: argv subprocesses, no shell interpolation;
    one bounded logcat owner, screenshots and command output survive failures.
    Verification: every command result is serialized before status admission.
    """

    def __init__(self, directory, package):
        self.directory, self.package = directory, package
        self.commands = []
        self.offline_enabled = True

    def run(self, *arguments, check=True):
        """Purpose: execute one known tool contract and retain its real result.
        Invocation: snapshot/install/tap. Contract: no shell, explicit argv;
        nonzero diagnostic observations are retained with check=False.
        Verification: command log is rewritten before propagating a failure.
        """
        result = subprocess.run(arguments, capture_output=True, timeout=60)
        self.commands.append({"at": time.time(), "argv": list(arguments),
                              "status": result.returncode,
                              "stdout": result.stdout.decode(errors="replace"),
                              "stderr": result.stderr.decode(errors="replace")})
        (self.directory / "commands.json").write_text(json.dumps(self.commands, indent=2))
        if check:
            result.check_returncode()
        return result.stdout.decode(errors="replace")

    def require_offline(self, label):
        """Purpose: refuse installation/launch while guest networking remains.
        Invocation: offline setup, each install, launch and completed UI action.
        Contract: two AOSP connectivity readbacks must each name no default;
        IPv4/IPv6 default routes and UP global interface addresses must be empty.
        This also rejects Ethernet, which radio switches alone do not exclude.
        Read-only observations are retained beside screenshots; no network
        setting is written by shell. Any missing/changed contract blocks launch.
        Verification: actual AOSP API30/35 dump source and host negative cases;
        a real CI run is still required to establish the guest's observed state.
        """
        if not self.offline_enabled:
            return
        observations = {}
        commands = (
            ("connectivity-before", ("dumpsys", "connectivity")),
            ("ipv4-default", ("ip", "-4", "route", "show", "default")),
            ("ipv6-default", ("ip", "-6", "route", "show", "default")),
            ("global-addresses", ("ip", "-o", "addr", "show", "up", "scope", "global")),
            ("connectivity-after", ("dumpsys", "connectivity")),
        )
        for name, arguments in commands:
            text = self.run("adb", "shell", *arguments)
            observations[name] = text
            (self.directory / f"{label}-{name}.txt").write_text(text)
        for name in ("connectivity-before", "connectivity-after"):
            defaults = [line.strip() for line in observations[name].splitlines()
                        if line.strip().startswith("Active default network:")]
            if defaults != ["Active default network: none"]:
                raise RuntimeError("Offline preflight could not establish no default network")
        if any(observations[name].strip() for name in (
                "ipv4-default", "ipv6-default", "global-addresses")):
            raise RuntimeError("Offline preflight found a remaining guest route or address")

    def set_offline(self):
        """Purpose: set up the fresh test guest through its intended Settings UI.
        Invocation: main, before the first APK installation. Contract: open only
        the two canonical Settings actions, observe a unique labelled switch,
        tap at most once if needed, then wait for its requested checked state.
        Reuse the existing 30-second transition window and captured snapshots;
        never change preferences, radios or connectivity through a shell API.
        Require independent network absence after Airplane ON and Wi-Fi OFF;
        allow teardown the same bounded transition window before rejecting it.
        Verification: host state-transition replay; actual guest UI unexercised
        until the separately authorized CI run records these screenshots.
        Visual: the labelled Settings switches are captured before/after taps.
        """
        if not self.offline_enabled:
            return
        settings = (("airplane", "AIRPLANE_MODE_SETTINGS", "Airplane mode", True),
                    ("wifi", "WIFI_SETTINGS", "Use Wi\u2011Fi", False))
        for name, action, label, desired in settings:
            self.run("adb", "shell", "am", "start", "-W", "-a",
                     "android.settings." + action, "-p", SETTINGS_PACKAGE)
            deadline = time.monotonic() + UI_TRANSITION_WINDOW_SECONDS
            tapped, attempt = False, 0
            while True:
                tree, _, _ = self.snapshot(f"offline-{name}-{attempt}")
                toggle = select_settings_toggle(tree, label, allow_absent=True)
                if toggle is not None and toggle[0] == desired:
                    break
                if time.monotonic() >= deadline:
                    raise RuntimeError(f"Settings did not establish the offline state: {label}")
                if toggle is not None and not tapped:
                    x, y = toggle[1]
                    self.run("adb", "shell", "input", "tap", str(x), str(y))
                    tapped = True
                attempt += 1
        deadline = time.monotonic() + UI_TRANSITION_WINDOW_SECONDS
        attempt = 0
        while True:
            try:
                self.require_offline(f"offline-ready-{attempt}")
                return
            except RuntimeError:
                if time.monotonic() >= deadline:
                    raise
            attempt += 1

    def download(self, url, filename):
        """Purpose: retain and hash the exact requested APK before installing.
        Invocation: initial/candidate install. Contract: HTTPS response 200,
        streamed bounded download; APKs remain outside uploaded evidence.
        Verification: actual file length and SHA-256 are returned to summary.
        """
        if not url.startswith("https://"):
            raise ValueError("An HTTPS APK URL is required")
        digest, total = hashlib.sha256(), 0
        with urllib.request.urlopen(url, timeout=60) as response, filename.open("xb") as output:
            if response.status != 200 or not response.url.startswith("https://"):
                raise ValueError("APK response must remain HTTPS with status 200")
            while chunk := response.read(1024 * 1024):
                total += len(chunk)
                if total > 512 * 1024 * 1024:
                    raise ValueError("APK exceeds the diagnostic download budget")
                output.write(chunk)
                digest.update(chunk)
        return {"bytes": total, "sha256": digest.hexdigest(), "url": url}

    def snapshot(self, label):
        """Purpose: observe the rendered screen, hierarchy and authoritative PID.
        Invocation: startup and after every action. Contract: UI Automator's
        null-root/idle-timeout results are transitional within the named window.
        Require its publication marker and a unique fresh path before reading;
        never act on an older dump after its zero-status early-return path.
        Retain the pre-dump image separately and refresh the paired screenshot
        after publication so a startup image cannot masquerade as the later UI.
        A recognized null-root/idle-timeout also retains a fresh transition
        frame before checking the deadline. These frames are observations only;
        they never authorize a tap or replace a missing published hierarchy.
        Verification: recorded null-root-to-published-dump contract replay and
        deadline capture replay; CI uploads include terminal transition frames.
        A malformed published hierarchy still fails explicitly.
        """
        image = subprocess.run(["adb", "exec-out", "screencap", "-p"],
                               capture_output=True, timeout=30, check=True).stdout
        (self.directory / (label + "-before-dump.png")).write_bytes(image)
        deadline = time.monotonic() + UI_TRANSITION_WINDOW_SECONDS
        attempt = 0
        while True:
            remote = f"/data/local/tmp/manager-ui-{label}-{attempt}.xml"
            output = self.run("adb", "shell", "uiautomator", "dump", remote)
            if "dumped to: " + remote in output:
                break
            error = self.commands[-1]["stderr"]
            if not any(message in error for message in (
                "null root node returned by UiTestAutomationBridge",
                "could not get idle state",
            )):
                raise RuntimeError("UI Automator returned without publishing a hierarchy")
            # Retain authority observations during the transition; each following
            # dump performs AOSP's own blocking idle wait, with no sleep loop.
            self.run("adb", "shell", "dumpsys", "activity", "activities", check=False)
            self.run("adb", "shell", "pidof", self.package, check=False)
            image = subprocess.run(["adb", "exec-out", "screencap", "-p"],
                                   capture_output=True, timeout=30, check=True).stdout
            (self.directory / f"{label}-transition-{attempt}.png").write_bytes(image)
            if time.monotonic() >= deadline:
                raise RuntimeError("No UI hierarchy published within the startup transition window")
            attempt += 1
        xml = self.run("adb", "shell", "cat", remote)
        (self.directory / (label + ".xml")).write_text(xml)
        image = subprocess.run(["adb", "exec-out", "screencap", "-p"],
                               capture_output=True, timeout=30, check=True).stdout
        (self.directory / (label + ".png")).write_bytes(image)
        activity = self.run("adb", "shell", "dumpsys", "activity", "activities")
        (self.directory / (label + "-activities.txt")).write_text(activity)
        pid = self.run("adb", "shell", "pidof", self.package, check=False).strip()
        print(json.dumps({"screen": label, "pid": pid,
                          "controls": [{k: n.get(k) for k in ("text", "resource-id", "content-desc")}
                                       for n in ET.fromstring(xml).iter("node")
                                       if n.get("package") == self.package and
                                       (n.get("text") or n.get("content-desc"))]}), flush=True)
        return ET.fromstring(xml), activity, pid

    def navigate(self, label, actions):
        """Purpose: follow only exact UI controls requested for this test phase.
        Invocation: fresh install, then upgraded install. Contract: no guessed
        coordinates or preference writes; zero actions cannot claim UI success.
        Explicit permission-button resource IDs use the same unique observed
        bounds path as app controls; system dialogs never count as a manager.
        An explicit tap-visible action targets an enabled app node's own center
        for coachmarks; it does not skip the following screenshot or final check.
        A published hierarchy can precede its controls: observe fresh snapshots
        within the existing startup window until the exact selector is present.
        Never retry ambiguous/malformed controls or declare absence an app exit.
        Verification: CI retains every selector-wait tree and the terminal
        resumed activity/PID check; no action is skipped to pass the sequence.
        Independent offline readbacks precede launch and follow app actions;
        loss of that prerequisite stops navigation without accepting coverage.
        """
        self.require_offline(label + "-before-launch")
        self.run("adb", "shell", "am", "start", "-W", "-n",
                 self.package + "/com.applisto.appcloner.activity.StartActivity")
        tree, activity, pid = self.snapshot(label + "-start")
        for index, selector in enumerate(actions):
            deadline = time.monotonic() + UI_TRANSITION_WINDOW_SECONDS
            attempt = 0
            control = select_control(tree, selector, self.package, allow_absent=True)
            while control is None:
                if time.monotonic() >= deadline:
                    raise RuntimeError(f"Requested control did not appear: {selector}")
                tree, activity, pid = self.snapshot(label + f"-wait-{index}-{attempt}")
                control = select_control(tree, selector, self.package, allow_absent=True)
                attempt += 1
            x, y = control
            self.run("adb", "shell", "input", "tap", str(x), str(y))
            tree, activity, pid = self.snapshot(label + f"-tap-{index}")
            self.require_offline(label + f"-after-tap-{index}")
        # A trace capture is useful observation while the actual startup settles.
        # Ten seconds covers the captured 3.3-second phone exit with margin.
        with (self.directory / (label + "-settle-logcat.txt")).open("wb") as output:
            capture = subprocess.Popen(["adb", "logcat", "-v", "threadtime", "*:W",
                                        "AppClonerResearch:I", "ACZCMP:S"], stdout=output,
                                       stderr=subprocess.STDOUT)
            try:
                capture.wait(timeout=10)
                raise RuntimeError("Diagnostic logcat ended during startup observation")
            except subprocess.TimeoutExpired:
                pass
            finally:
                if capture.poll() is None:
                    capture.terminate()
                    capture.wait(timeout=10)
        tree, activity, pid = self.snapshot(label + "-settled")
        resumed = [line for line in activity.splitlines() if "mResumedActivity" in line
                   or "topResumedActivity" in line]
        manager = bool(pid) and any(self.package + "/com.applisto.appcloner.activity.MainActivity"
                                   in line for line in resumed)
        if actions and not manager:
            raise RuntimeError("Requested UI sequence did not leave a live resumed manager")
        return {"actions": len(actions), "pid": pid, "resumed": resumed,
                "manager_observed": manager, "main_flow_verified": bool(actions) and manager,
                "cloning_verified": False}


def main():
    """Purpose: test a candidate through real UI and an optional retained-data update.
    Invocation: environment provided by the workflow. Contract: package syntax
    validated before ADB; baseline/candidate installation uses install -r and
    neither clears app data. UI_ACTIONS applies to the first install only;
    UPGRADE_UI_ACTIONS applies after its retained-data update and requires a
    previous APK. Settings establishes a disconnected guest before installation;
    route/address observations guard every install and app launch. Both lists
    are bounded independently; empty upgrade actions preserve inspection-only
    behavior. Publish the primary result before supplementary captures; record
    each capture failure without replacing an earlier UI/setup exception. A
    failed capture also fails an otherwise successful diagnostic explicitly.
    Persist each downloaded APK's identity before installation/navigation so a
    failed candidate never disappears from the phase/build correlation record.
    Verification: artifact summary records each phase and exact APK identity.
    """
    package = os.environ.get("APP_PACKAGE", "com.applisto.appclonez")
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+", package):
        raise ValueError("Invalid Android package name")
    actions = json.loads(os.environ.get("UI_ACTIONS", "[]"))
    upgrade_actions = json.loads(os.environ.get("UPGRADE_UI_ACTIONS", "[]"))
    for name, sequence in (("UI_ACTIONS", actions), ("UPGRADE_UI_ACTIONS", upgrade_actions)):
        if not isinstance(sequence, list) or len(sequence) > 20:
            raise ValueError(name + " must be a bounded JSON list")
    if upgrade_actions and not os.environ.get("PREVIOUS_URL", ""):
        raise ValueError("UPGRADE_UI_ACTIONS requires a previous APK")
    directory = Path("artifacts")
    directory.mkdir()
    diagnostic = Diagnostic(directory, package)
    diagnostic.offline_enabled = os.environ.get("OFFLINE_GUEST", "") == "1"
    summary = {"package": package, "coverage": "manager-ui" if actions or upgrade_actions else "inspection-only",
               "cloning_verified": False, "phases": []}
    try:
        diagnostic.run("adb", "wait-for-device")
        diagnostic.run("adb", "shell", "getprop", "ro.build.version.sdk")
        diagnostic.run("adb", "shell", "getprop", "ro.product.cpu.abi")
        diagnostic.set_offline()
        previous = os.environ.get("PREVIOUS_URL", "")
        urls = ([previous] if previous else []) + [os.environ["APK_URL"]]
        baseline_pkgs = set(diagnostic.run("adb", "shell", "pm", "list", "packages").split())
        (directory / "packages-baseline.txt").write_text("\n".join(sorted(baseline_pkgs)))
        for index, url in enumerate(urls):
            label = "baseline" if previous and index == 0 else "candidate"
            apk = Path(label + ".apk")
            identity = diagnostic.download(url, apk)
            phase = {"label": label, "apk": identity, "cloning_verified": False}
            summary["phases"].append(phase)
            save_summary(directory, summary)
            diagnostic.require_offline(label + "-before-install")
            diagnostic.run("adb", "install", "-r", "--no-incremental", str(apk))
            phase_actions = actions if index == 0 else upgrade_actions
            pre_clone_pkgs = set(diagnostic.run("adb", "shell", "pm", "list", "packages").split())
            try:
                result = diagnostic.navigate(label, phase_actions)
                phase.update(result)
                if previous and index == 1 and not result["manager_observed"]:
                    raise RuntimeError("Upgrade did not retain a live manager screen")
            except RuntimeError as nav_err:
                # A clone build makes the UI undumpable; tolerate that one case so the
                # post-tap clone-package poll below still runs instead of aborting the phase.
                if os.environ.get("CLONE_WAIT_TOLERANT", "") != "1" or "No UI hierarchy published" not in str(nav_err):
                    raise
                phase["navigate_busy_after_taps"] = str(nav_err)[:200]
            if phase_actions:
                with (directory / (label + "-clone-wait-logcat.txt")).open("wb") as clone_out:
                    clone_cap = subprocess.Popen(["adb", "logcat", "-v", "threadtime", "*:I"],
                                                 stdout=clone_out, stderr=subprocess.STDOUT)
                    try:
                        clone_cap.wait(timeout=180)
                    except subprocess.TimeoutExpired:
                        pass
                    finally:
                        if clone_cap.poll() is None:
                            clone_cap.terminate()
                            clone_cap.wait(timeout=10)
                now_pkgs = set(diagnostic.run("adb", "shell", "pm", "list", "packages").split())
                cloned = sorted(now_pkgs - pre_clone_pkgs)
                (directory / (label + "-packages-after.txt")).write_text("\n".join(sorted(now_pkgs)))
                phase["cloned_packages"] = cloned
                phase["cloning_verified"] = bool(cloned)
                if cloned:
                    summary["cloning_verified"] = True
            save_summary(directory, summary)
        summary["diagnostic_completed"] = True
    except Exception:
        summary["error"] = traceback.format_exc()
        raise
    finally:
        had_error = "error" in summary
        save_summary(directory, summary)
        capture_errors = []
        for name, args in [("exit-info", ["dumpsys", "activity", "exit-info", package]),
                           ("logcat", ["logcat", "-d", "-v", "threadtime"] ),
                           ("dropbox-anr", ["dumpsys", "dropbox", "--print", "data_app_anr"]),
                           ("dropbox-crash", ["dumpsys", "dropbox", "--print", "data_app_crash"]),
                           ("dropbox-native-crash", ["dumpsys", "dropbox", "--print", "data_app_native_crash"])]:
            try:
                text = diagnostic.run("adb", "shell", *args, check=False)
                (directory / (name + ".txt")).write_text(text)
            except Exception:
                capture_errors.append({"capture": name, "error": traceback.format_exc()})
                summary["diagnostic_capture_errors"] = capture_errors
                summary["diagnostic_completed"] = False
                if not had_error:
                    summary["error"] = "Supplementary diagnostic collection failed"
            save_summary(directory, summary)
        if capture_errors and not had_error:
            raise RuntimeError("Supplementary diagnostic collection failed")


if __name__ == "__main__":
    main()
