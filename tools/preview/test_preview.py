"""Local protocol tests. No Android SDK, browser or connected device required."""
import ast
import re
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import preview
import sharing


class PreviewTests(unittest.TestCase):
    def test_builds_both_previews_together(self):
        with patch.object(preview.subprocess, "run") as run:
            preview.build(True)
        command = run.call_args.args[0]
        self.assertIn("-PreaderPreview=true", command)
        self.assertIn(":app:assemblePreview", command)
        self.assertIn(":app:assemblePaperPreview", command)

    def test_edition_switch_routes_launch_pages_and_input(self):
        emulator = preview.Emulator(Path("."))
        with patch.object(emulator, "shell", return_value="Broadcast completed: result=-1") as shell:
            for paper, suffix in [(1, ".preview.paper"), (0, ".preview")]:
                target = preview.NAMESPACE + suffix + "/" + preview.NAMESPACE
                shell.reset_mock()
                state = {"action": "state", "paper": paper, "values": {"night": 0}}
                emulator.command(state)
                self.assertEqual(shell.call_args_list[0].args[-1], target + ".library.LibraryActivity")
                self.assertEqual(shell.call_args.args[-4:], (target + ".preview.PreviewReceiver", "--es", "state", "night:0"))
                emulator.command(state)
                self.assertEqual(shell.call_count, 3)  # Reapplying controls leaves the current page open.
                for page in preview.PAGES:
                    emulator.command({"action": "page", "paper": paper, "page": page})
                    self.assertEqual(shell.call_args.args[-4:], (target + ".preview.PreviewReceiver", "--es", "page", page))
                emulator.command({"action": "gesture", "paper": paper, "from": [10, 20]})
                self.assertEqual(shell.call_args.args, ("input", "tap", "10", "20"))
                emulator.command({"action": "back", "paper": paper})
                self.assertEqual(shell.call_args.args, ("input", "keyevent", "KEYCODE_BACK"))

    def test_invalid_switch_and_stale_input_do_not_touch_device(self):
        emulator = preview.Emulator(Path("."))
        with patch.object(emulator, "shell") as shell:
            for paper in [True, "1", 2, -1, None]:
                with self.assertRaises(ValueError):
                    emulator.command({"action": "state", "paper": paper, "values": {"night": 0}})
            for command in [{"action": "state", "values": {"night": 2}}, {"action": "page", "page": "reader"},
                            {"action": "back"}, {"action": "gesture", "from": [10, 20]}]:
                with self.assertRaises(ValueError):
                    emulator.command({**command, "paper": 1})
            shell.assert_not_called()

    def test_control_ids_are_unique(self):
        source = (preview.HERE / "index.html").read_text(encoding="utf8")
        ids = re.findall(r'\bid="([^"]+)"', source)
        self.assertEqual(len(ids), len(set(ids)))
        self.assertTrue({"phone", "paper", "back"} <= set(ids))

    def test_viewer_uses_only_the_configured_network(self):
        net = sharing.interface("10.24.3.19/24")
        self.assertEqual(str(net.network), "10.24.3.0/24")
        for host in ["0.0.0.0/0", "127.0.0.1/8", "10.24.3.0/24", "10.24.3.255/24", "10.24.3.19"]:
            with self.subTest(host=host), self.assertRaises(ValueError):
                sharing.interface(host)

    def test_viewer_static_files_are_separate(self):
        self.assertEqual(set(sharing.VIEWER_FILES), {"/", "/viewer.css", "/viewer.js"})
        for name, _ in sharing.VIEWER_FILES.values():
            self.assertTrue((sharing.HERE / name).is_file())
        self.assertNotIn("/control", (sharing.HERE / "viewer.js").read_text(encoding="utf8"))
        viewer = Mock(path="/control")
        sharing.ViewerHandler.do_POST(viewer)
        viewer.send_error.assert_called_once_with(405)

    def test_frames_share_a_capture_and_change_tag_after_refresh(self):
        with patch.object(sharing.time, "monotonic", side_effect=[1, 1.01, 1.02, 2, 2.1]):
            images = iter([b"first", b"second"])
            frames = sharing.Frames(lambda: next(images))
            first = frames.get()
            self.assertEqual(first, frames.get())
            self.assertNotEqual(first[1], frames.get()[1])

    def test_slow_capture_does_not_hold_a_stale_frame(self):
        with patch.object(sharing.time, "monotonic", side_effect=[1, 1.16, 1.13, 1.18, 1.34]):
            images = iter([b"moving", b"next"])
            frames = sharing.Frames(lambda: next(images))
            first = frames.get()
            self.assertEqual(first, frames.get())  # Request from a viewer while ADB was busy.
            self.assertNotEqual(first, frames.get())

    def test_state_keeps_explicit_zero_and_missing_defaults(self):
        values = {"night": 1, "accentColor": 0, "frostBlurQuarterDp": 0}
        self.assertEqual(preview.state_data(values), "night:1,accentColor:0,frostBlurQuarterDp:0")

    def test_invalid_parameters(self):
        for invalid in [{"night": True}, {"mode": 1}, {"foo": 1}, {"gridColumns": 1},
                        {"clearTintAlpha": 256}, {"titleSize": "22"}, {"navigationHeight": 55.5}]:
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                preview.state_data({"night": 0, **invalid})

    def test_touch(self):
        self.assertEqual(preview.gesture({"from": [0, 1519]}, 720, 1520), ["input", "tap", "0", "1519"])
        swipe = {"from": [11, 12], "to": [11, 12], "duration": 700}
        self.assertEqual(preview.gesture(swipe, 720, 1520), ["input", "swipe", "11", "12", "11", "12", "700"])
        for invalid in [{"from": [720, 1]}, {"to": [0, -1]}, {"duration": 1501}, {"from": ["x", 2]}]:
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                preview.gesture({**swipe, **invalid}, 720, 1520)

    def test_only_known_destinations(self):
        emulator = preview.Emulator(Path("."))
        with patch.object(emulator, "shell", return_value="Broadcast completed: result=-1") as shell:
            for page in preview.PAGES:
                emulator.command({"action": "page", "page": page})
                self.assertEqual(shell.call_args.args[-1], page)
            with self.assertRaises(ValueError):
                emulator.command({"action": "page", "page": "unknown"})
            shell.return_value = "Broadcast completed: result=0"
            with self.assertRaises(RuntimeError):
                emulator.command({"action": "page", "page": "settings"})

    def test_ui_and_bridge_ranges_match(self):
        source = (preview.HERE / "app.js").read_text(encoding="utf8")
        rows = [ast.literal_eval(line.strip().rstrip(",")) for line in source.splitlines()
                if line.lstrip().startswith('["') and line.rstrip().endswith("],")]
        self.assertEqual({row[0]: tuple(row[2:4]) for row in rows},
                         {k: v for k, v in preview.LIMITS.items() if k != "night"})


if __name__ == "__main__":
    unittest.main()
