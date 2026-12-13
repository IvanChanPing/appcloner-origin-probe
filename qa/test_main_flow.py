"""Purpose: guard exact UI selection with real emulator hierarchy captures.
Invocation: python3 -B -m unittest discover -s qa -p 'test_main_flow.py'.
Contract: fixtures are unchanged XML from api35-retained-upgrade (Home and
notifications), api35-selector-ready (terms), and api35-approved-upgrade (Apps).
No ADB or app-state mutations.
Verification: exercises the real selector; an Android run must separately
establish that a physical tap advances the coachmark or creates a clone.
"""

import copy
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

import main_flow
from main_flow import Diagnostic, save_summary, select_control, select_settings_toggle


FIXTURES = Path(__file__).with_name("fixtures")
APP = "com.applisto.appclonez"
PERMISSION = "com.android.permissioncontroller:id/permission_"


class CapturedSelectionTest(unittest.TestCase):
    """Purpose: cover captured Home/Apps coachmarks and existing strict controls.
    Invocation: unittest discovery. Contract: each case parses its own complete
    captured hierarchy; negative variants mutate only that in-memory tree.
    Verification: defaults, conjunction, explicit bounds, malformed and ambiguous
    controls. Apps selects the bottom grid icon, not the Home card's Apps button.
    """

    def tree(self, name):
        return ET.fromstring((FIXTURES / name).read_bytes())

    def home(self, tree):
        return next(node for node in tree.iter("node")
                    if node.get("content-desc") == "Home")

    def test_default_still_requires_clickable_owner(self):
        with self.assertRaises(ValueError):
            select_control(self.tree("home.xml"), {"content-desc": "Home"}, APP)

    def test_explicit_visible_target_uses_selected_node(self):
        selector = {"content-desc": "Home", "tap-visible": True}
        original = dict(selector)
        self.assertEqual(select_control(self.tree("home.xml"), selector, APP), (27, 588))
        self.assertEqual(selector, original)

    def test_absent_visible_target_remains_transitional(self):
        self.assertIsNone(select_control(
            self.tree("home.xml"), {"text": "not on this screen", "tap-visible": True},
            APP, allow_absent=True))

    def test_visible_flag_is_explicit_boolean_true(self):
        for value in (False, None, 0, 1, "true"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                select_control(self.tree("home.xml"),
                               {"content-desc": "Home", "tap-visible": value}, APP)

    def test_visible_mode_requires_supported_nonempty_attributes(self):
        for selector in ({"tap-visible": True},
                         {"content-desc": "Home", "text": "", "tap-visible": True},
                         {"x": 27, "tap-visible": True}):
            with self.subTest(selector=selector), self.assertRaises(ValueError):
                select_control(self.tree("home.xml"), selector, APP)

    def test_ambiguous_visible_target_is_rejected(self):
        tree = self.tree("home.xml")
        tree.append(copy.deepcopy(self.home(tree)))
        with self.assertRaises(ValueError):
            select_control(tree, {"content-desc": "Home", "tap-visible": True}, APP)

    def test_disabled_or_wrong_package_target_is_rejected(self):
        for attribute, value in (("enabled", "false"), ("package", "other.package")):
            tree = self.tree("home.xml")
            self.home(tree).set(attribute, value)
            with self.subTest(attribute=attribute), self.assertRaises(ValueError):
                select_control(tree, {"content-desc": "Home", "tap-visible": True}, APP)

    def test_invalid_visible_bounds_are_rejected(self):
        for bounds in ("[0,0][0,0]", "[-1,0][54,616]", "invalid"):
            tree = self.tree("home.xml")
            self.home(tree).set("bounds", bounds)
            with self.subTest(bounds=bounds), self.assertRaises(ValueError):
                select_control(tree, {"content-desc": "Home", "tap-visible": True}, APP)

    def test_system_permission_cannot_use_visible_mode(self):
        with self.assertRaises(ValueError):
            select_control(self.tree("notifications.xml"),
                           {"resource-id": PERMISSION + "deny_button", "tap-visible": True}, APP)

    def test_existing_permission_buttons_are_unchanged(self):
        for name, center in (("allow_button", (160, 351)), ("deny_button", (160, 411))):
            with self.subTest(name=name):
                self.assertEqual(select_control(self.tree("notifications.xml"),
                                                {"resource-id": PERMISSION + name}, APP), center)

    def test_existing_terms_button_is_unchanged(self):
        self.assertEqual(select_control(self.tree("terms.xml"), {"text": "I agree"}, APP),
                         (241, 426))

    def test_compound_apps_selector_disambiguates_navigation_tab(self):
        tree = self.tree("apps.xml")
        with self.assertRaises(ValueError):
            select_control(tree, {"content-desc": "Apps"}, APP)
        selector = {"content-desc": "Apps", "resource-id": APP + ":id/p"}
        original = dict(selector)
        self.assertEqual(select_control(tree, selector, APP), (81, 588))
        self.assertEqual(selector, original)
        selector["tap-visible"] = True
        self.assertEqual(select_control(tree, selector, APP), (81, 588))

    def test_compound_selector_requires_every_attribute(self):
        selector = {"content-desc": "Apps", "text": "Home"}
        self.assertIsNone(select_control(self.tree("apps.xml"), selector, APP,
                                         allow_absent=True))
        with self.assertRaises(ValueError):
            select_control(self.tree("apps.xml"), selector, APP)

    def test_compound_selector_still_rejects_duplicate_targets(self):
        tree = self.tree("apps.xml")
        target = next(node for node in tree.iter("node")
                      if node.get("content-desc") == "Apps"
                      and node.get("resource-id") == APP + ":id/p")
        tree.append(copy.deepcopy(target))
        with self.assertRaises(ValueError):
            select_control(tree, {"content-desc": "Apps", "resource-id": APP + ":id/p"}, APP)

    def test_compound_selector_validates_all_values(self):
        for value in ("", None, False, 1, ["Apps"]):
            with self.subTest(value=value), self.assertRaises(ValueError):
                select_control(self.tree("apps.xml"),
                               {"content-desc": "Apps", "resource-id": value}, APP)

    def test_compound_permission_selector_keeps_owner_and_conjunction(self):
        tree = self.tree("notifications.xml")
        resource = PERMISSION + "deny_button"
        target = next(node for node in tree.iter("node") if node.get("resource-id") == resource)
        selector = {"resource-id": resource, "text": target.get("text")}
        self.assertEqual(select_control(tree, selector, APP), (160, 411))
        selector["text"] = "different permission choice"
        self.assertIsNone(select_control(tree, selector, APP, allow_absent=True))


class OfflinePreflightTest(unittest.TestCase):
    """Purpose: refuse unsafe Settings targets and remaining guest networking.
    Invocation: the existing host suite. Contract: protocol-level XML/state
    fixtures exercise the production selectors and offline gate, not an Android
    reproduction. Real Settings/Clone behavior still requires the CI artifact.
    Verification: duplicates, malformed state, app-owner separation, Ethernet,
    changed connectivity and refusal before app launch.
    """

    def tree(self, checked="false", label="Airplane mode"):
        """Purpose: model the observed UI Automator node-attribute contract.
        Invocation: selector/state tests. Contract: explicit test-only Settings
        row, labelled text and adjacent checkable control; no live UI claim.
        Verification: tests alter only their own in-memory hierarchy.
        """
        tree = ET.Element("hierarchy")
        row = ET.SubElement(tree, "node", package="com.android.settings",
                            enabled="true", clickable="true", bounds="[0,0][100,80]")
        ET.SubElement(row, "node", package="com.android.settings", text=label,
                      enabled="true", clickable="false")
        ET.SubElement(row, "node", package="com.android.settings", checkable="true",
                      checked=checked, enabled="true", clickable="true")
        return tree

    def test_settings_setup_reuses_bounds_without_admitting_app_actions(self):
        """Purpose: keep Settings setup separate from requested app actions.
        Invocation: host suite. Contract: real shared selector and model row.
        Verification: correct bounds, wrong owner and unrelated setting refusal.
        """
        tree = self.tree()
        self.assertEqual(select_settings_toggle(tree, "Airplane mode"), (False, (50, 40)))
        with self.assertRaises(ValueError):
            select_control(tree, {"text": "Airplane mode"}, APP)
        with self.assertRaises(ValueError):
            select_settings_toggle(tree, "an unrelated setting")

    def test_ambiguous_disabled_and_unknown_states_are_rejected(self):
        """Purpose: stop unsafe setup before a tap. Invocation: host suite.
        Contract: duplicate/disabled/invalid in-memory controls.
        Verification: none can provide an admitted Settings state.
        """
        tree = self.tree()
        tree.append(copy.deepcopy(tree[0]))
        with self.assertRaises(ValueError):
            select_settings_toggle(tree, "Airplane mode")
        for state in ("", "unknown", "1"):
            with self.subTest(state=state), self.assertRaises(ValueError):
                select_settings_toggle(self.tree(checked=state), "Airplane mode")
        tree = self.tree()
        tree[0][-1].set("enabled", "false")
        with self.assertRaises(ValueError):
            select_settings_toggle(tree, "Airplane mode")

    def test_transition_taps_once_and_waits_for_the_checked_readback(self):
        """Purpose: prevent a second tap from undoing a pending setting change.
        Invocation: host replay. Contract: two old states, then confirmation.
        Verification: one tap only, followed by the independent network gate.
        """
        with tempfile.TemporaryDirectory() as temporary:
            diagnostic = Diagnostic(Path(temporary), APP)
            snapshots = [(self.tree(state), "", "") for state in ("false", "false", "true")]
            snapshots.append((self.tree("false", "Use Wi\u2011Fi"), "", ""))
            with patch.object(diagnostic, "snapshot", side_effect=snapshots), patch.object(
                    diagnostic, "run", return_value="") as run, patch.object(
                    diagnostic, "require_offline") as gate:
                diagnostic.set_offline()
            taps = [call.args for call in run.call_args_list
                    if call.args[:4] == ("adb", "shell", "input", "tap")]
            self.assertEqual(taps, [("adb", "shell", "input", "tap", "50", "40")])
            gate.assert_called_once_with("offline-ready-0")

    def test_network_teardown_can_settle_but_keeps_its_deadline(self):
        """Purpose: distinguish pending radio teardown from a final failure.
        Invocation: host replay. Contract: real setup loop, no network mutation.
        Verification: a later disconnected observation succeeds; the same
        failure beyond the 30-second window still propagates.
        """
        with tempfile.TemporaryDirectory() as temporary:
            for expires in (False, True):
                diagnostic = Diagnostic(Path(temporary), APP)
                snapshots = [(self.tree("true"), "", ""),
                             (self.tree("false", "Use Wi\u2011Fi"), "", "")]
                with patch.object(diagnostic, "snapshot", side_effect=snapshots), patch.object(
                        diagnostic, "run", return_value=""), patch.object(
                        diagnostic, "require_offline", side_effect=[RuntimeError("pending"), None]) as gate, patch(
                        "main_flow.time.monotonic", side_effect=[0, 0, 0, 31 if expires else 1]):
                    if expires:
                        with self.assertRaisesRegex(RuntimeError, "pending"):
                            diagnostic.set_offline()
                    else:
                        diagnostic.set_offline()
                self.assertEqual(gate.call_count, 1 if expires else 2)

    def test_network_gate_rejects_ethernet_routes_addresses_and_changed_default(self):
        """Purpose: reject connectivity that radio switches do not describe.
        Invocation: host suite. Contract: AOSP dump and route/address shapes.
        Verification: remaining Ethernet and changing/missing default evidence
        cannot pass, including after an initially disconnected observation.
        """
        disconnected = "Active default network: none\n"
        cases = [(disconnected, "", "", "", disconnected),
                 ("Active default network: 100\n", "", "", "", disconnected),
                 (disconnected, "default via 10.0.2.2 dev eth0\n", "", "", disconnected),
                 (disconnected, "", "default via fe80::1 dev eth0\n", "", disconnected),
                 (disconnected, "", "", "2: eth0 inet 10.0.2.15/24 scope global\n", disconnected),
                 (disconnected, "", "", "", "Active default network: 101\n"),
                 ("", "", "", "", disconnected)]
        with tempfile.TemporaryDirectory() as temporary:
            for index, outputs in enumerate(cases):
                diagnostic = Diagnostic(Path(temporary), APP)
                with self.subTest(index=index), patch.object(diagnostic, "run", side_effect=outputs):
                    if index == 0:
                        diagnostic.require_offline("check")
                    else:
                        with self.assertRaises(RuntimeError):
                            diagnostic.require_offline("check")

    def test_failed_network_gate_never_starts_the_app(self):
        """Purpose: keep an unsealed app from starting after a failed gate.
        Invocation: real navigate owner with a denied precondition.
        Contract/Verification: no ADB launch or other command is reached.
        """
        with tempfile.TemporaryDirectory() as temporary:
            diagnostic = Diagnostic(Path(temporary), APP)
            with patch.object(diagnostic, "require_offline", side_effect=RuntimeError("online")), patch.object(
                    diagnostic, "run") as run:
                with self.assertRaisesRegex(RuntimeError, "online"):
                    diagnostic.navigate("blocked", [])
            run.assert_not_called()


class FailureReportTest(unittest.TestCase):
    """Purpose: keep a primary failure visible when later evidence capture fails.
    Invocation: host suite with the real main/report owners and isolated files.
    Contract: replay subprocess failure at its production boundary; no Android
    or power-loss claim. Verification: original exception, retained JSON and
    previous report generation survive the selected secondary failure.
    """

    def test_trace_timeout_does_not_replace_the_primary_error(self):
        """Purpose: reproduce the exact finally-masks-primary failure pattern.
        Invocation: real main entrypoint. Contract: setup fails, then DropBox
        times out; other captures remain collectable. Verification: primary
        exception and both error records survive; installation is never reached.
        """
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary) / "artifacts"
            diagnostic = Diagnostic(directory, APP)

            def observe(*arguments, **kwargs):
                if arguments[2:5] == ("dumpsys", "dropbox", "--print"):
                    raise subprocess.TimeoutExpired(arguments, 60)
                return "captured\n"

            with patch.dict("main_flow.os.environ", {"APK_URL": "https://example.test/a.apk"},
                            clear=True), patch("main_flow.Path", return_value=directory), patch(
                    "main_flow.Diagnostic", return_value=diagnostic), patch.object(
                    diagnostic, "run", side_effect=observe), patch.object(
                    diagnostic, "set_offline", side_effect=RuntimeError("offline rejected")), patch.object(
                    diagnostic, "download") as download:
                with self.assertRaisesRegex(RuntimeError, "offline rejected"):
                    main_flow.main()
            download.assert_not_called()
            report = json.loads((directory / "summary.json").read_text())
            self.assertIn("offline rejected", report["error"])
            self.assertEqual(report["diagnostic_capture_errors"][0]["capture"], "dropbox-anr")
            self.assertIn("TimeoutExpired", report["diagnostic_capture_errors"][0]["error"])
            self.assertTrue((directory / "exit-info.txt").is_file())
            self.assertTrue((directory / "logcat.txt").is_file())

    def test_failed_navigation_retains_the_exact_candidate_identity(self):
        """Purpose: keep the failing build correlated with its UI/ANR capture.
        Invocation: real main owner with the captured UI-timeout failure shape.
        Contract: replay only external operations, no emulator execution.
        Verification: failed candidate remains in the retained phase receipt.
        """
        identity = {"sha256": "95a5ad29940b04aaa5ecdb50b33710c9a5ab0f113d2c7f79b0b8f7522ec50ee5",
                    "bytes": 186007124, "url": "https://example.test/retained.apk"}
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary) / "artifacts"
            diagnostic = Diagnostic(directory, APP)
            with patch.dict("main_flow.os.environ", {"APK_URL": identity["url"]}, clear=True), patch(
                    "main_flow.Path", side_effect=lambda name: Path(temporary) / name), patch(
                    "main_flow.Diagnostic", return_value=diagnostic), patch.object(
                    diagnostic, "run", return_value="captured"), patch.object(
                    diagnostic, "set_offline"), patch.object(
                    diagnostic, "require_offline"), patch.object(
                    diagnostic, "download", return_value=identity), patch.object(
                    diagnostic, "navigate", side_effect=RuntimeError("No UI hierarchy published")):
                with self.assertRaisesRegex(RuntimeError, "No UI hierarchy published"):
                    main_flow.main()
            report = json.loads((directory / "summary.json").read_text())
            self.assertEqual(report["phases"][0]["apk"], identity)
            self.assertFalse(report["phases"][0]["cloning_verified"])
            self.assertIn("No UI hierarchy published", report["error"])

    def test_failed_replace_retains_the_previous_complete_report(self):
        """Purpose: avoid truncating evidence while publishing a later update.
        Invocation: real writer on isolated files. Contract: deny only replace
        after the new file is synced. Verification: old JSON and pending bytes
        remain; the failed publication is not acknowledged as success.
        """
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            save_summary(directory, {"error": "primary"})
            original = (directory / "summary.json").read_bytes()
            with patch("main_flow.os.replace", side_effect=OSError("replace refused")):
                with self.assertRaisesRegex(OSError, "replace refused"):
                    save_summary(directory, {"error": "later"})
            self.assertEqual((directory / "summary.json").read_bytes(), original)
            pending = list(directory.glob("summary-pending-*"))
            self.assertEqual(len(pending), 1)
            self.assertFalse(pending[0].name.startswith("."))
            self.assertEqual(json.loads(pending[0].read_text()), {"error": "later"})


class SnapshotTransitionTest(unittest.TestCase):
    """Purpose: retain a current frame when a real null-root dump cannot publish.
    Invocation: the existing CI unittest discovery. Contract: exercise the real
    snapshot/run chain with run49026720198's zero-status/null-root response and
    live PID/activity; only subprocess results and monotonic time are replayed.
    Verification: timeout still propagates, no unpublished XML is read, and a
    separately named frame survives after the final failed observation.
    """

    def test_null_root_deadline_retains_fresh_frame_without_accepting_xml(self):
        calls = []
        frames = iter((b"before-dump", b"after-null-root"))

        def replay(arguments, **kwargs):
            arguments = list(arguments)
            calls.append(arguments)
            error = b""
            if arguments == ["adb", "exec-out", "screencap", "-p"]:
                output = next(frames)
            elif arguments[1:4] == ["shell", "uiautomator", "dump"]:
                output = b""
                error = b"ERROR: null root node returned by UiTestAutomationBridge.\n"
            elif arguments[1:4] == ["shell", "dumpsys", "activity"]:
                output = b"topResumedActivity=com.applisto.appclonez/com.applisto.appcloner.activity.MainActivity"
            elif arguments[1:3] == ["shell", "pidof"]:
                output = b"4572\n"
            else:
                raise AssertionError(arguments)
            return subprocess.CompletedProcess(arguments, 0, output, error)

        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            with patch("main_flow.subprocess.run", side_effect=replay), patch(
                    "main_flow.time.monotonic", side_effect=(0, 31)):
                with self.assertRaisesRegex(RuntimeError, "No UI hierarchy published"):
                    Diagnostic(directory, APP).snapshot("clone")
            self.assertEqual((directory / "clone-before-dump.png").read_bytes(), b"before-dump")
            self.assertEqual((directory / "clone-transition-0.png").read_bytes(), b"after-null-root")
            self.assertFalse((directory / "clone.xml").exists())
            self.assertFalse((directory / "clone.png").exists())
            self.assertFalse(any(arguments[1:3] == ["shell", "cat"] for arguments in calls))


if __name__ == "__main__":
    unittest.main()
