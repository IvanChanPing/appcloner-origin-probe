"""Purpose: guard exact UI selection with real emulator hierarchy captures.
Invocation: python3 -B -m unittest discover -s qa -p 'test_main_flow.py'.
Contract: fixtures are unchanged XML from api35-retained-upgrade (Home and
notifications), api35-selector-ready (terms), and api35-approved-upgrade (Apps).
No ADB or app-state mutations.
Verification: exercises the real selector; an Android run must separately
establish that a physical tap advances the coachmark or creates a clone.
"""

import copy
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

from main_flow import select_control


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


if __name__ == "__main__":
    unittest.main()
