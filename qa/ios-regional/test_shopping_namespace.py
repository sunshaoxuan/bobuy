import argparse
from contextlib import ExitStack
import subprocess
import unittest
from unittest.mock import Mock, patch

from shopping_preview import check_shared_namespace, container_name, start_database


class ShoppingNamespaceTest(unittest.TestCase):
    def test_container_argument(self):
        self.assertEqual(container_name("bobuy-qa.node_1"), "bobuy-qa.node_1")
        for value in ("host:network", "--host", "node/child", "foo bar", "node\n", ""):
            with self.subTest(value=value), self.assertRaises(argparse.ArgumentTypeError):
                container_name(value)

    @patch("shopping_preview.os.readlink", return_value="net:[123]")
    @patch("shopping_preview.subprocess.check_output")
    def test_requires_same_non_host_namespace(self, docker, _readlink):
        docker.side_effect = ["isolated-bridge\n", "net:[123]\n"]
        check_shared_namespace("qa-node")
        docker.side_effect = ["isolated-bridge\n", "net:[456]\n"]
        with self.assertRaisesRegex(ValueError, "same approved node"):
            check_shared_namespace("qa-node")
        docker.reset_mock()
        docker.side_effect = ["host\n"]
        with self.assertRaisesRegex(ValueError, "isolated Docker bridge"):
            check_shared_namespace("qa-node")
        self.assertEqual(docker.call_count, 1)

    @patch("shopping_preview.check_shared_namespace")
    @patch("shopping_preview.subprocess.run")
    @patch("shopping_preview.subprocess.check_output", return_value="db-id\n")
    def test_ports_and_cleanup_in_shared_namespace(self, docker, stop, namespace):
        with ExitStack() as cleanup:
            result = start_database(cleanup, {}, "fixture", "qa-node",
                                    Mock(side_effect=[40000, 40001]), 40000)
        self.assertEqual(result, ("db-id", 40001, 40001))
        self.assertEqual(docker.call_count, 1)
        args = docker.call_args.args[0]
        self.assertIn("container:qa-node", args)
        self.assertIn("PGPORT=40001", args)
        self.assertIn("listen_addresses=127.0.0.1", args)
        self.assertEqual(args[-2:], ["-p", "40001"])
        self.assertNotIn("-p", args[:args.index("postgres:16-alpine")])
        self.assertEqual(stop.call_args.args[0], ["docker", "stop", args[args.index("--name") + 1]])
        namespace.assert_called_once_with("qa-node")

    @patch("shopping_preview.check_shared_namespace")
    @patch("shopping_preview.subprocess.run")
    @patch("shopping_preview.subprocess.check_output", side_effect=subprocess.CalledProcessError(1, "docker"))
    def test_start_failure_still_attempts_cleanup(self, docker, stop, _namespace):
        with self.assertRaises(subprocess.CalledProcessError), ExitStack() as cleanup:
            start_database(cleanup, {}, "fixture", "qa-node", lambda: 40001, 40000)
        args = docker.call_args.args[0]
        self.assertEqual(stop.call_args.args[0], ["docker", "stop", args[args.index("--name") + 1]])
