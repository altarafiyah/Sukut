# SPDX-License-Identifier: GPL-3.0-only
import importlib.util
import json
import os
from pathlib import Path
import socket
import tempfile
import threading
import unittest
from unittest.mock import patch


MODULE = Path(__file__).parents[1] / "package/contents/code/sukut_toggle.py"
SPEC = importlib.util.spec_from_file_location("sukut_toggle", MODULE)
toggle = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(toggle)


class FakeHost:
    def __init__(self, path, **status):
        self.status = {"host": 1, "mode": 0, "preferredMode": 2, "setupCompleted": True, **status}
        self.requests = []
        path.parent.mkdir(parents=True, exist_ok=True)
        self.server = socket.socket(socket.AF_UNIX, socket.SOCK_SEQPACKET)
        self.server.bind(str(path))
        self.server.listen()
        self.server.settimeout(0.1)
        self.running = True
        self.worker = threading.Thread(target=self.serve, daemon=True)
        self.worker.start()

    def serve(self):
        while self.running:
            try:
                connection, _ = self.server.accept()
            except TimeoutError:
                continue
            with connection:
                data = connection.recv(4096).decode().split("\x1f")
                self.requests.append(data)
                if data == ["read"]:
                    connection.send(b"1" + json.dumps(self.status).encode())
                elif data[0] == "select":
                    self.status["mode"] = int(data[1])
                    connection.send(b"1")
                elif data[0] == "settings":
                    mode = data[1].removeprefix("PreferredMode=")
                    self.status["preferredMode"] = int(mode)
                    connection.send(b"1")
                elif data[0] == "background":
                    key = "advancedBackgroundDb" if self.status.get("advancedOptimized") else "optimizedBackgroundDb"
                    self.status[key] = int(data[1])
                    connection.send(b"1")
                else:
                    connection.send(b"1")

    def close(self):
        self.running = False
        self.worker.join()
        self.server.close()


class ToggleTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        location = patch.dict(os.environ, {"XDG_RUNTIME_DIR": temporary.name})
        location.start()
        self.addCleanup(location.stop)

    def host(self, variant="native", **state):
        host = FakeHost(toggle.runtime() / toggle.SOCKETS[variant], **state)
        self.addCleanup(host.close)
        return host

    def test_all_locations_are_found_and_active_host_wins(self):
        native = self.host()
        snap = self.host("snap")
        flatpak = self.host("flatpak", mode=3)
        self.assertEqual(toggle.discover()[0], "flatpak")
        self.assertTrue(native.requests and snap.requests and flatpak.requests)

    def test_start_stop_uses_saved_mode_without_touching_volume(self):
        host = self.host(preferredMode=3)
        with patch.object(toggle.subprocess, "Popen") as process:
            self.assertEqual(toggle.change("on")["mode"], 3)
            self.assertEqual(toggle.change("off")["mode"], 0)
            process.assert_not_called()
        self.assertEqual([x for x in host.requests if x[0] != "read"], [["select", "3"], ["select", "0"]])

    def test_stopped_host_does_not_launch_on_status_or_off(self):
        with patch.object(toggle, "start_host") as start:
            self.assertIsNone(toggle.discover())
            self.assertEqual(toggle.change("off")["mode"], 0)
            start.assert_not_called()

    def test_setup_blocks_start(self):
        host = self.host(setupCompleted=False)
        with self.assertRaisesRegex(toggle.ControlError, "setup"):
            toggle.change("on")
        self.assertEqual(host.requests, [["read"]])

    def test_multiple_active_hosts_fail_without_writing(self):
        a, b = self.host(mode=1), self.host("snap", mode=2)
        with self.assertRaisesRegex(toggle.ControlError, "several-hosts"):
            toggle.change("off")
        self.assertEqual(a.requests, [["read"]])
        self.assertEqual(b.requests, [["read"]])

    def test_mode_selection_while_off_prepares_the_next_start(self):
        host = self.host()
        result = toggle.change("mode", 3)
        self.assertEqual((result["mode"], result["preferred"]), (0, 3))
        self.assertIn(["settings", "PreferredMode=3"], host.requests)
        self.assertNotIn(["select", "3"], host.requests)
        self.assertEqual(toggle.change("on")["mode"], 3)

    def test_mode_selection_while_filtering_keeps_the_saved_route(self):
        host = self.host(mode=1)
        self.assertEqual(toggle.change("mode", 2)["mode"], 2)
        self.assertIn(["select", "2"], host.requests)

    def test_background_uses_optimized_control(self):
        host = self.host("snap", mode=2, liveBackground=True, amplificationDb=4)
        self.assertEqual(toggle.change("background", -8)["background"], -8)
        self.assertEqual(host.status["amplificationDb"], 4)
        self.assertEqual([x for x in host.requests if x[0] != "read"], [["background", "-8"]])

    def test_advanced_background_can_be_saved_while_off(self):
        host = self.host(liveBackground=True, advancedOptimized=True,
                         optimizedBackgroundDb=-2, advancedVoiceDb=1, advancedMusicDb=-20)
        result = toggle.change("background", -13)
        self.assertEqual((result["mode"], result["background"]), (0, -13))
        self.assertEqual(host.status["optimizedBackgroundDb"], -2)
        self.assertEqual(host.status["advancedVoiceDb"], 1)
        self.assertEqual(host.status["advancedMusicDb"], -20)

    def test_background_is_inactive_for_other_modes_and_old_hosts(self):
        host = self.host(mode=3, liveBackground=True)
        with self.assertRaisesRegex(toggle.ControlError, "optimized-only"):
            toggle.change("background", -8)
        host.status.update(mode=2, liveBackground=False)
        with self.assertRaisesRegex(toggle.ControlError, "update"):
            toggle.change("background", -8)
        self.assertTrue(all(request == ["read"] for request in host.requests))

    def test_off_only_stops_the_active_variant(self):
        native, snap = self.host(), self.host("snap", mode=1)
        self.assertEqual(toggle.change("off")["variant"], "snap")
        self.assertEqual(native.requests, [["read"]])
        self.assertIn(["select", "0"], snap.requests)


if __name__ == "__main__":
    unittest.main()

