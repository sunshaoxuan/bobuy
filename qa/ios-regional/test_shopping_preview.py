import os
from pathlib import Path
import tempfile
import unittest

from shopping_preview import admission, read_credentials


class ShoppingGatewayTest(unittest.TestCase):
    def test_only_shopping_routes_are_forwarded(self):
        for method, route in (
            ("GET", "/api/cart"),
            ("POST", "/api/cart/lines"),
            ("PATCH", "/api/cart/123/lines/456"),
            ("DELETE", "/api/cart/123/lines/456?expectedVersion=1"),
            ("POST", "/api/auth/login"),
            ("PUT", "/api/auth/profile/addresses/61a744a1-aef6-4a35-beed-cbb35715f193/primary"),
        ):
            self.assertEqual(admission(method, route), "private")
        for method, route in (
            ("POST", "/api/checkout"),
            ("GET", "/api/cart/audio/capabilities"),
            ("POST", "/api/cart/text-requests"),
            ("POST", "/api/auth/register"),
            ("GET", "/api/merchant"),
            ("GET", "//bobuy.cc/products"),
            ("GET", "/assets/%2e%2e/private"),
            ("PATCH", "/api/cart/123/lines/456/link"),
        ):
            self.assertIsNone(admission(method, route))

    def test_refuses_world_readable_credentials(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "fixture"
            path.write_text("{}")
            os.chmod(path, 0o644)
            with self.assertRaisesRegex(ValueError, "private regular file"):
                read_credentials(path)


if __name__ == "__main__":
    unittest.main()
