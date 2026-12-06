"""Validate the generated build's sole destination before compiling or signing."""
import plistlib
import re
from pathlib import Path
import sys


RUN_CONFIG = """
schemes:
  Bobuy:
    build:
      targets:
        Bobuy: [run]
    run:
      config: Debug
"""
DEVICE_TEST_CONFIG = """
  ShoppingDeviceTests:
    type: bundle.ui-testing
    platform: iOS
    sources: [ShoppingDeviceTests]
    dependencies:
      - target: Bobuy
    settings:
      base:
        GENERATE_INFOPLIST_FILE: YES
        PRODUCT_BUNDLE_IDENTIFIER: cc.bobuy.app.ShoppingDeviceTests
schemes:
  Bobuy:
    build:
      targets:
        Bobuy: [run, test]
        ShoppingDeviceTests: [test]
    run:
      config: Debug
    test:
      config: Debug
      targets: [ShoppingDeviceTests]
"""


def verify(root):
    info = plistlib.loads((root / "AppInfo.plist").read_bytes())
    domains = info.get("WKAppBoundDomains")
    pattern = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.ts\.net"
    if not isinstance(domains, list) or len(domains) != 1 or not re.fullmatch(pattern, domains[0], re.ASCII):
        raise ValueError("Expected a single isolated HTTPS node")
    if "NSAppTransportSecurity" in info:
        raise ValueError("Unexpected transport override")
    host = domains[0]
    origin = "https://" + host
    expected = {
        "SitePolicy.swift": [f'URL(string: "{origin}")', f'if host == "{host}"',
                             f"url.origin === '{origin}'", "ignore-previous-rules", "^https://" + host.replace(".", "[.]") + "/"],
        "RegionPageBridge.swift": [f'origin.host == "{host}"', f"location.origin === '{origin}'", f"location.origin !== '{origin}'"],
        "SiteLanguage.swift": [f'securityOrigin.host == "{host}"', "[0, 443].contains"],
        "BobuyApp.swift": ["configuration.limitsNavigationsToAppBoundDomains = true", "configuration.websiteDataStore = .nonPersistent()"],
    }
    for name, strings in expected.items():
        text = (root / "Bobuy" / name).read_text()
        if "bobuy.cc" in text or "bobuy[.]cc" in text or not all(value in text for value in strings):
            raise ValueError(f"Origin or transport check failed in {name}")
    project = (root / "project.yml").read_text()
    if ("PRODUCT_BUNDLE_IDENTIFIER: cc.bobuy.app\n" not in project or "BobuyUITests:" in project
            or not project.endswith((RUN_CONFIG, DEVICE_TEST_CONFIG))):
        raise ValueError("Unexpected QA build identity")


if __name__ == "__main__":
    try:
        verify(Path(sys.argv[1]))
    except (ValueError, OSError, IndexError) as error:
        sys.exit(f"QA verification stopped: {error}")
