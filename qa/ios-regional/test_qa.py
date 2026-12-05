import io
import plistlib
from pathlib import Path
import subprocess
import sys
import tarfile
import textwrap
import tempfile
import unittest

from prepare import IOS_SHA, checked_host, configure
from preview import allowed_target, build_preview, REGION_SHA
from verify_qa import verify


class ConfigurationTest(unittest.TestCase):
    def test_only_exact_tailscale_hostname(self):
        self.assertEqual(checked_host("isolated.fixture.ts.net"), "isolated.fixture.ts.net")
        for value in ("", "bobuy.cc", "localhost", "127.0.0.1", "https://isolated.fixture.ts.net",
                      "isolated.fixture.ts.net:443", "isolated.fixture.ts.net/",
                      "*.fixture.ts.net", "isolated.fixture.ts.net.evil.example",
                      "isolated@fixture.ts.net", "isolated.fixture.ts.net\n"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                checked_host(value)

    def test_exact_source_creates_debug_project_for_existing_profile(self):
        archive = subprocess.check_output(["git", "archive", IOS_SHA, "ios"])
        with tempfile.TemporaryDirectory() as scratch:
            with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
                tar.extractall(scratch, filter="data")
            app = Path(scratch) / "ios"
            configure(app, "isolated.fixture.ts.net")
            verify(app)
            project = (app / "project.yml").read_text()
            self.assertIn("PRODUCT_BUNDLE_IDENTIFIER: cc.bobuy.app\n", project)
            self.assertIn("        Bobuy: [run]\n", project)
            self.assertIn("BoBuy QA", project)
            script = project.split("        script: |\n", 1)[1].split("\n    settings:", 1)[0]
            script = textwrap.dedent(script).replace('/usr/bin/python3 ', f'"{sys.executable}" ')
            settings = {
                "SRCROOT": str(app),
                "PRODUCT_BUNDLE_IDENTIFIER": "cc.bobuy.app",
                "CONFIGURATION": "Debug",
                "ACTION": "build",
                "DEPLOYMENT_LOCATION": "NO",
            }
            subprocess.run(["sh", "-c", script], env=settings, check=True)
            for overrides in (
                {"CONFIGURATION": "Release"},
                {"ACTION": "install"},
                {"DEPLOYMENT_LOCATION": "YES"},
                {"PRODUCT_BUNDLE_IDENTIFIER": "cc.bobuy.app.qa"},
            ):
                with self.subTest(overrides=overrides):
                    result = subprocess.run(
                        ["sh", "-c", script], env=settings | overrides, capture_output=True, text=True,
                    )
                    self.assertEqual(result.returncode, 1)
                    self.assertIn("local Debug builds only", result.stderr)
            self.assertFalse((app / "BobuyUITests").exists())
            self.assertIn('return .blocked', (app / "Bobuy/SitePolicy.swift").read_text())
            plist = app / "AppInfo.plist"
            info = plistlib.loads(plist.read_bytes())
            info["WKAppBoundDomains"].append("bobuy.cc")
            plist.write_bytes(plistlib.dumps(info))
            with self.assertRaises(ValueError):
                verify(app)

    def test_gateway_path_admission(self):
        for path in ("/products?query=589778", "/api/storefront/product-browse/preview-costco-jp",
                     "/assets/index-a123.js"):
            self.assertTrue(allowed_target(path), path)
        for path in ("https://bobuy.cc/", "//bobuy.cc/", "/%2fexample.com", "/.env",
                     "/@fs/etc/passwd", "/api/auth/login", "/api/cart",
                     "/api/storefront/product-browse/%2e%2e/profile"):
            self.assertFalse(allowed_target(path), path)

    def test_preview_wrapper_uses_pinned_script_and_synthetic_sku(self):
        source = subprocess.check_output(["git", "show", f"{REGION_SHA}:scripts/preview-regional-shelves.py"], text=True)
        script = build_preview(source)
        compile(script, "preview_test", "exec")
        self.assertIn("query=589778", script)
        self.assertIn("'589778'", script)
        self.assertIn("gateway(web)", script)
        self.assertIn("127.0.0.1", script)


if __name__ == "__main__":
    unittest.main()
