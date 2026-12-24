#!/usr/bin/env python3
"""Kiểm thử FIX04: truyền cấu hình Perfetto qua stdin của adb shell -T.

Toàn bộ kiểm thử dùng adb giả trên host, không truy cập thiết bị và không
tạo trace thật.
"""

from __future__ import annotations

import contextlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import summit_r3 as r3  # noqa: E402

FAKE_SERIAL = "FAKE_SERIAL_R3"
FAKE_TOKEN = "0123456789abcdef"
REMOTE_TRACE = f"/data/misc/perfetto-traces/summit-r3-{FAKE_TOKEN}.pftrace"

FAKE_ADB_TEMPLATE = r'''#!{python}
import json
import sys
import time
from pathlib import Path

root = Path({root!r})
args = sys.argv[1:]
try:
    behavior = json.loads((root / "behavior.json").read_text(encoding="utf-8"))
except Exception:
    behavior = {{}}

with (root / "calls.jsonl").open("a", encoding="utf-8") as handle:
    handle.write(json.dumps(args) + "\n")

if args[:1] == ["devices"]:
    sys.stdout.write(
        "List of devices attached\n"
        + str(behavior.get("serial", {serial!r}))
        + "\tdevice\n"
    )
    sys.exit(0)

if "push" in args:
    sys.stdout.write("unexpected push\n")
    sys.exit(0)

if "shell" in args and "perfetto" in args:
    data = sys.stdin.buffer.read()
    (root / "stdin.bin").write_bytes(data)
    mode = behavior.get("capture", "ok")
    if mode == "timeout":
        time.sleep(float(behavior.get("sleep", 5)))
        sys.exit(0)
    sys.stdout.write(str(behavior.get("capture_stdout", "")))
    sys.stderr.write(str(behavior.get("capture_stderr", "")))
    sys.exit(int(behavior.get("capture_exit", 0)))

if "pull" in args:
    local = Path(args[-1])
    mode = behavior.get("pull", "ok")
    if mode == "timeout":
        time.sleep(float(behavior.get("sleep", 5)))
        sys.exit(0)
    if mode == "fail":
        if behavior.get("partial"):
            local.write_bytes(b"partial")
        sys.stderr.write(str(behavior.get("pull_stderr", "")))
        sys.exit(int(behavior.get("pull_exit", 1)))
    if mode == "empty":
        local.write_bytes(b"")
        sys.exit(0)
    local.write_bytes(
        str(behavior.get("trace_bytes", "fake-trace-for-capture-test")).encode("utf-8")
    )
    sys.stdout.write(str(behavior.get("pull_stdout", "")))
    sys.exit(int(behavior.get("pull_exit", 0)))

if "rm" in args:
    mode = behavior.get("cleanup", "ok")
    if mode == "timeout":
        time.sleep(float(behavior.get("sleep", 5)))
        sys.exit(0)
    if mode == "fail":
        sys.stderr.write(str(behavior.get("cleanup_stderr", "cleanup failed")))
        sys.exit(int(behavior.get("cleanup_exit", 1)))
    sys.exit(0)

sys.exit(0)
'''


def make_fake_adb(root: Path, behavior: dict | None = None) -> Path:
    root.mkdir(parents=True, exist_ok=True)
    (root / "behavior.json").write_text(
        json.dumps(behavior or {}),
        encoding="utf-8",
    )
    script = root / "adb"
    script.write_text(
        FAKE_ADB_TEMPLATE.format(python=sys.executable, root=str(root), serial=FAKE_SERIAL),
        encoding="utf-8",
    )
    script.chmod(0o700)
    return script


def read_calls(root: Path) -> list[list[str]]:
    path = root / "calls.jsonl"
    if not path.is_file():
        return []
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line]


def run_capture_cli(
    tmp_path: Path,
    behavior: dict | None = None,
    *,
    config_path: Path | None = None,
    config_bytes: bytes | None = None,
    token: str = FAKE_TOKEN,
    timeout_overrides: dict[str, float] | None = None,
) -> dict:
    fake_root = tmp_path / "fake"
    adb_path = make_fake_adb(fake_root, behavior or {})
    run_root = tmp_path / "runs"
    argv = [
        "capture",
        "--scenario",
        "grid_open",
        "--run-root",
        str(run_root),
    ]
    if config_bytes is not None:
        config_path = tmp_path / "custom.pbtxt"
        config_path.write_bytes(config_bytes)
    if config_path is not None:
        argv.extend(["--config", str(config_path)])

    analyze_mock = mock.Mock(return_value=({"status": "OK"}, 0))
    write_mock = mock.Mock()
    token_mock = mock.Mock(return_value=token)
    patches = [
        mock.patch.object(r3, "build_preflight", return_value={"ok": True}),
        mock.patch.object(
            r3.shutil,
            "which",
            side_effect=lambda name: str(adb_path) if name == "adb" else None,
        ),
        mock.patch.object(r3.secrets, "token_hex", token_mock),
        mock.patch.object(r3, "analyze_trace_path", analyze_mock),
        mock.patch.object(r3, "write_analysis_outputs", write_mock),
    ]
    for name, value in (timeout_overrides or {}).items():
        patches.append(mock.patch.object(r3, name, value))

    with contextlib.ExitStack() as stack:
        for patch in patches:
            stack.enter_context(patch)
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = r3.main(argv)

    run_dir = None
    for line in out.getvalue().splitlines():
        if line.startswith("RUN_DIR="):
            run_dir = Path(line.split("=", 1)[1])
            break
    if run_dir is None and run_root.is_dir():
        dirs = [item for item in run_root.iterdir() if item.is_dir()]
        if len(dirs) == 1:
            run_dir = dirs[0]
    run_json = None
    if run_dir is not None and (run_dir / "run.json").is_file():
        run_json = json.loads((run_dir / "run.json").read_text(encoding="utf-8"))
    capture_log = None
    if run_dir is not None and (run_dir / "capture.log").is_file():
        capture_log = (run_dir / "capture.log").read_text(encoding="utf-8")
    stdin_file = fake_root / "stdin.bin"
    return {
        "code": code,
        "stdout": out.getvalue(),
        "stderr": err.getvalue(),
        "run_dir": run_dir,
        "run_json": run_json,
        "capture_log": capture_log,
        "calls": read_calls(fake_root),
        "stdin": stdin_file.read_bytes() if stdin_file.is_file() else None,
        "analyze_mock": analyze_mock,
        "write_mock": write_mock,
        "token_mock": token_mock,
    }


def capture_call(calls: list[list[str]]) -> list[str]:
    matches = [call for call in calls if "perfetto" in call]
    if len(matches) != 1:
        raise AssertionError(f"expected one perfetto call, got {len(matches)}")
    return matches[0]


class Fix04CaptureTransportTests(unittest.TestCase):
    def test_default_config_exact_bytes_and_command_contract(self) -> None:
        default_bytes = r3.PERFETTO_CONFIG.read_bytes()
        self.assertTrue(default_bytes)
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-default-") as tmp:
            result = run_capture_cli(Path(tmp))
            self.assertEqual(result["code"], 0, result)
            self.assertIn("STATUS=OK", result["stdout"])
            calls = result["calls"]
            self.assertGreaterEqual(len(calls), 4)
            capture = capture_call(calls)
            self.assertEqual(
                capture,
                [
                    "-s",
                    FAKE_SERIAL,
                    "shell",
                    "-T",
                    "perfetto",
                    "--txt",
                    "-c",
                    "-",
                    "-o",
                    REMOTE_TRACE,
                ],
            )
            self.assertNotIn("-n", capture)
            self.assertNotIn("-t", capture)
            self.assertFalse(any("push" in call for call in calls))
            self.assertFalse(any("/data/local/tmp" in arg for call in calls for arg in call))
            result["token_mock"].assert_called_once_with(8)
            self.assertTrue(result["stdin"] == default_bytes)
            self.assertEqual(result["stdin"], default_bytes)

            pull = [call for call in calls if "pull" in call]
            self.assertEqual(len(pull), 1)
            run_dir = result["run_dir"]
            self.assertIsNotNone(run_dir)
            assert run_dir is not None
            self.assertEqual(
                pull[0],
                ["-s", FAKE_SERIAL, "pull", REMOTE_TRACE, str(run_dir / "trace.pftrace")],
            )

            cleanup = [call for call in calls if "rm" in call]
            self.assertEqual(len(cleanup), 1)
            self.assertEqual(
                cleanup[0],
                ["-s", FAKE_SERIAL, "shell", "rm", "-f", REMOTE_TRACE],
            )
            self.assertNotIn("*", " ".join(cleanup[0]))
            self.assertEqual([call for call in calls if "perfetto" in call].count(capture), 1)

            self.assertIsNotNone(result["run_json"])
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "OK")
            self.assertFalse(run_json["synthetic"])
            self.assertEqual(run_json["config"], "tools/rendering-v4/perfetto.pbtxt")
            self.assertEqual(run_json["trace_bytes"], len(b"fake-trace-for-capture-test"))
            self.assertNotIn("warnings", run_json)
            result["analyze_mock"].assert_called_once()
            result["write_mock"].assert_called_once()
            self.assertNotIn(
                default_bytes.decode("utf-8", errors="replace"),
                result["capture_log"] or "",
            )

    def test_custom_config_exact_bytes_reach_stdin(self) -> None:
        custom_bytes = (
            b"duration_ms: 12345\n"
            b"# custom bytes: \xc3\xa9\xff $(echo not-a-shell)\n"
            b"buffers { size_kb: 64 }\n"
        )
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-custom-") as tmp:
            result = run_capture_cli(Path(tmp), config_bytes=custom_bytes)
            self.assertEqual(result["code"], 0, result)
            self.assertEqual(result["stdin"], custom_bytes)
            capture = capture_call(result["calls"])
            self.assertEqual(capture[2:7], ["shell", "-T", "perfetto", "--txt", "-c"])
            self.assertEqual(capture[capture.index("-c") + 1], "-")
            self.assertEqual(capture[capture.index("-o") + 1], REMOTE_TRACE)
            self.assertFalse(any("duration_ms" in arg for arg in capture))
            for call in result["calls"]:
                self.assertNotIn("$(echo not-a-shell)", " ".join(call))
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["config"], "custom-config")

    def test_perfetto_exit1_errno13_writes_run_json_cleanup_once_no_retry(self) -> None:
        behavior = {
            "capture_exit": 1,
            "capture_stderr": (
                f"perfetto_cmd.cc:348 Could not open /data/misc/perfetto-traces/secret.pftrace "
                f"serial={FAKE_SERIAL} ip=10.1.2.3 (errno: 13, Permission denied)\n"
            ),
        }
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-errno13-") as tmp:
            result = run_capture_cli(Path(tmp), behavior)
            self.assertEqual(result["code"], r3.EXIT_TOOL_OR_DATA_ERROR)
            run_dir = result["run_dir"]
            assert run_dir is not None
            self.assertTrue((run_dir / "run.json").is_file())
            self.assertFalse((run_dir / "summary.json").exists())
            self.assertEqual(result["stdin"], r3.PERFETTO_CONFIG.read_bytes())
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "PERFETTO_FAILED")
            self.assertEqual(run_json["error"]["code"], "PERFETTO_FAILED")
            self.assertIn("perfetto thoát mã 1", run_json["error"]["message"])
            calls = result["calls"]
            self.assertEqual(len([call for call in calls if "perfetto" in call]), 1)
            self.assertFalse(any("pull" in call for call in calls))
            cleanup = [call for call in calls if "rm" in call]
            self.assertEqual(len(cleanup), 1)
            self.assertEqual(cleanup[0][-2:], ["-f", REMOTE_TRACE])
            log = result["capture_log"] or ""
            self.assertIn("errno: 13", log)
            self.assertIn("Permission denied", log)
            for secret in (FAKE_SERIAL, "10.1.2.3", "/data/misc/perfetto-traces", "/data/local/tmp"):
                self.assertNotIn(secret, log)

    def test_capture_timeout_writes_run_json_and_cleans_once(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-timeout-") as tmp:
            result = run_capture_cli(
                Path(tmp),
                {"capture": "timeout", "sleep": 2},
                timeout_overrides={"CAPTURE_TIMEOUT": 0.2},
            )
            self.assertEqual(result["code"], r3.EXIT_TOOL_OR_DATA_ERROR)
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "PERFETTO_TIMEOUT")
            self.assertEqual(run_json["error"]["code"], "PERFETTO_TIMEOUT")
            calls = result["calls"]
            self.assertEqual(len([call for call in calls if "perfetto" in call]), 1)
            self.assertFalse(any("pull" in call for call in calls))
            self.assertEqual(len([call for call in calls if "rm" in call]), 1)
            assert result["run_dir"] is not None
            self.assertFalse((result["run_dir"] / "summary.json").exists())
            self.assertIn("timeout", result["capture_log"] or "")

    def test_pull_failure_distinct_from_empty_and_removes_partial(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-pull-") as tmp:
            result = run_capture_cli(
                Path(tmp),
                {"pull": "fail", "partial": True, "pull_stderr": f"serial={FAKE_SERIAL}"},
            )
            self.assertEqual(result["code"], r3.EXIT_TOOL_OR_DATA_ERROR)
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "PULL_FAILED")
            self.assertEqual(run_json["error"]["code"], "PULL_FAILED")
            assert result["run_dir"] is not None
            self.assertFalse((result["run_dir"] / "trace.pftrace").exists())
            self.assertFalse((result["run_dir"] / "summary.json").exists())
            calls = result["calls"]
            self.assertEqual(len([call for call in calls if "perfetto" in call]), 1)
            self.assertEqual(len([call for call in calls if "pull" in call]), 1)
            self.assertEqual(len([call for call in calls if "rm" in call]), 1)
            self.assertNotIn(FAKE_SERIAL, result["capture_log"] or "")

    def test_pull_timeout_is_pull_failure(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-pull-timeout-") as tmp:
            result = run_capture_cli(
                Path(tmp),
                {"pull": "timeout", "sleep": 2},
                timeout_overrides={"PULL_TIMEOUT": 0.2},
            )
            self.assertEqual(result["code"], r3.EXIT_TOOL_OR_DATA_ERROR)
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "PULL_FAILED")
            self.assertIn("quá thời gian", run_json["error"]["message"])
            calls = result["calls"]
            self.assertEqual(len([call for call in calls if "pull" in call]), 1)
            self.assertEqual(len([call for call in calls if "rm" in call]), 1)

    def test_empty_trace_is_distinct_with_exit3(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-empty-") as tmp:
            result = run_capture_cli(Path(tmp), {"pull": "empty"})
            self.assertEqual(result["code"], r3.EXIT_EMPTY)
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "EMPTY_TRACE")
            self.assertEqual(run_json["error"]["code"], "EMPTY_TRACE")
            assert result["run_dir"] is not None
            self.assertFalse((result["run_dir"] / "trace.pftrace").exists())
            self.assertFalse((result["run_dir"] / "summary.json").exists())
            calls = result["calls"]
            self.assertEqual(len([call for call in calls if "perfetto" in call]), 1)
            self.assertEqual(len([call for call in calls if "pull" in call]), 1)
            self.assertEqual(len([call for call in calls if "rm" in call]), 1)

    def test_config_missing_and_read_failure_are_distinct(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-config-") as tmp:
            root = Path(tmp)
            missing = root / "missing.pbtxt"
            result_missing = run_capture_cli(root, config_path=missing)
            self.assertEqual(result_missing["code"], r3.EXIT_TOOL_OR_DATA_ERROR)
            run_json = result_missing["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "CONFIG_MISSING")
            self.assertEqual(run_json["error"]["code"], "CONFIG_MISSING")
            self.assertFalse(any("perfetto" in call for call in result_missing["calls"]))
            self.assertFalse(any("pull" in call for call in result_missing["calls"]))
            self.assertFalse(any("rm" in call for call in result_missing["calls"]))

            sub = root / "sub"
            sub.mkdir()
            config = sub / "config.pbtxt"
            config.write_bytes(b"duration_ms: 1\n")
            with mock.patch.object(Path, "read_bytes", side_effect=PermissionError("denied")):
                result_unreadable = run_capture_cli(sub, config_path=config)
            self.assertEqual(result_unreadable["code"], r3.EXIT_TOOL_OR_DATA_ERROR)
            run_json2 = result_unreadable["run_json"]
            assert run_json2 is not None
            self.assertEqual(run_json2["status"], "CONFIG_READ_FAILED")
            self.assertEqual(run_json2["error"]["code"], "CONFIG_READ_FAILED")
            self.assertNotIn(str(config), json.dumps(run_json2, ensure_ascii=False))
            self.assertFalse(any("perfetto" in call for call in result_unreadable["calls"]))
            self.assertFalse(any("pull" in call for call in result_unreadable["calls"]))
            self.assertFalse(any("rm" in call for call in result_unreadable["calls"]))

    def test_cleanup_failure_is_filtered_warning_and_does_not_mask_result(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-cleanup-") as tmp:
            result = run_capture_cli(
                Path(tmp),
                {"cleanup": "fail", "cleanup_exit": 7, "cleanup_stderr": f"serial={FAKE_SERIAL}"},
            )
            self.assertEqual(result["code"], 0)
            run_json = result["run_json"]
            assert run_json is not None
            self.assertEqual(run_json["status"], "OK")
            self.assertIn("warnings", run_json)
            self.assertTrue(any("exit=7" in item for item in run_json["warnings"]))
            log = result["capture_log"] or ""
            self.assertIn("Cảnh báo", log)
            self.assertIn("exit=7", log)
            self.assertNotIn(FAKE_SERIAL, log)
            self.assertNotIn("/data/misc/perfetto-traces", log)

        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-cleanup-main-") as tmp:
            result2 = run_capture_cli(
                Path(tmp),
                {
                    "capture_exit": 1,
                    "cleanup": "fail",
                    "cleanup_exit": 7,
                    "cleanup_stderr": f"serial={FAKE_SERIAL}",
                },
            )
            self.assertEqual(result2["code"], r3.EXIT_TOOL_OR_DATA_ERROR)
            run_json2 = result2["run_json"]
            assert run_json2 is not None
            self.assertEqual(run_json2["status"], "PERFETTO_FAILED")
            self.assertEqual(run_json2["error"]["code"], "PERFETTO_FAILED")
            self.assertTrue(any("exit=7" in item for item in run_json2.get("warnings", [])))

    def test_remote_trace_name_is_safe_and_token_driven(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix04-token-") as tmp:
            root = Path(tmp)
            token_a = "aaaaaaaaaaaaaaaa"
            token_b = "bbbbbbbbbbbbbbbb"
            result_a = run_capture_cli(root / "a", token=token_a)
            result_b = run_capture_cli(root / "b", token=token_b)
            self.assertEqual(result_a["code"], 0)
            self.assertEqual(result_b["code"], 0)
            path_a = capture_call(result_a["calls"])[-1]
            path_b = capture_call(result_b["calls"])[-1]
            self.assertEqual(path_a, f"/data/misc/perfetto-traces/summit-r3-{token_a}.pftrace")
            self.assertEqual(path_b, f"/data/misc/perfetto-traces/summit-r3-{token_b}.pftrace")
            self.assertNotEqual(path_a, path_b)
            for path in (path_a, path_b):
                self.assertRegex(
                    path,
                    r"^/data/misc/perfetto-traces/summit-r3-[0-9a-f]{16}\.pftrace$",
                )
                self.assertNotIn("*", path)
                self.assertNotIn("grid_open", path)


if __name__ == "__main__":
    unittest.main(verbosity=2)
