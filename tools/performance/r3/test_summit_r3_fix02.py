#!/usr/bin/env python3
"""Kiểm thử hồi quy FIX02: biên đo JVM cho TabManager và phạm vi marker lưới.

Toàn bộ fixture trong tệp này là bản sao tổng hợp từ
fixtures/synthetic_valid_grid_open.json, luôn mang nhãn SYNTHETIC_NOT_ANDROID;
không phải bằng chứng hiệu năng Android.
"""

from __future__ import annotations

import contextlib
import copy
import csv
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

FIXTURES = HERE / "fixtures"
VALID_FIXTURE = FIXTURES / "synthetic_valid_grid_open.json"
FRAMES_CSV = (
    "surface_frames,classified_frames,janky_frames,deadline_missed_frames,"
    "jank_percent,p50_ms,p90_ms,p95_ms,p99_ms,longest_ms\n"
    "3,2,1,1,50.0,18.0,22.0,22.0,22.0,22.0\n"
)
OPEN_GRID = "Summit open tab grid"
FILTER_GRID = "Summit filter tab grid"
SWITCH_TAB = "Summit switch active tab"
CAPTURE_MARKERS = (
    "Summit capture active tab",
    "Summit capture thumbnail",
    "Summit allocate thumbnail bitmap",
    "Summit thumbnail web.draw",
    "Summit publish thumbnail",
)
GRID_RESULT_MARKERS = (
    "Summit render tab cards",
    "Summit build tab cards",
    "Summit place tab cards",
)


def load_fixture(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def base_sections() -> list[dict]:
    return copy.deepcopy(load_fixture(VALID_FIXTURE)["sections"])


def fixture_with_sections(sections: list[dict], note: str) -> dict:
    data = copy.deepcopy(load_fixture(VALID_FIXTURE))
    data["note"] = note + "; KHÔNG phải trace Android."
    data["sections"] = sections
    return data


def section(
    sid: int,
    name: str,
    ts_ns: int,
    dur_ns: int,
    *,
    thread: str = "main:1",
    parent_id: int | None = None,
) -> dict:
    item = {
        "id": sid,
        "name": name,
        "ts_ns": ts_ns,
        "dur_ns": dur_ns,
        "thread": thread,
    }
    if parent_id is not None:
        item["parent_id"] = parent_id
    return item


def counterexample_grid_open_outside() -> dict:
    sections = base_sections()
    for item in sections:
        if item["id"] in range(2, 7):
            item["ts_ns"] += 100_000_000
        if item["id"] == 2:
            item.pop("parent_id", None)
    return fixture_with_sections(
        sections,
        "FIX02 phản ví dụ grid_open: 5 section capture dịch +100ms ra ngoài open 0-20ms",
    )


def counterexample_grid_filter_no_result() -> dict:
    sections = base_sections()
    sections.append(section(888, FILTER_GRID, 100_000_000, 100))
    return fixture_with_sections(
        sections,
        "FIX02 phản ví dụ grid_filter: chỉ thêm marker lọc rỗng tại 100ms, không có render/build/place trong root lọc",
    )


def counterexample_grid_select_before_open() -> dict:
    sections = base_sections()
    for item in sections:
        item["ts_ns"] += 10_000_000
    sections.append(section(888, SWITCH_TAB, 5_000_000, 10))
    return fixture_with_sections(
        sections,
        "FIX02 phản ví dụ grid_select: switch tại 5ms trước khi open (10-30ms) mở xong",
    )


def positive_grid_open_with_stray() -> dict:
    sections = base_sections()
    sections.append(section(900, "Summit render tab cards", 100_000_000, 10_000_000))
    sections.append(section(901, "Summit thumbnail web.draw", 2_000_000, 500_000, thread="worker:2"))
    return fixture_with_sections(
        sections,
        "FIX02 đối chứng dương grid_open kèm marker dư ngoài root và trên track khác",
    )


def positive_grid_filter() -> dict:
    sections = base_sections()
    sections.extend(
        [
            section(10, FILTER_GRID, 21_000_000, 9_000_000),
            section(11, "Summit render tab cards", 22_000_000, 4_000_000),
            section(12, "Summit build tab cards", 23_000_000, 2_000_000),
            section(13, "Summit place tab cards", 27_000_000, 1_000_000),
        ]
    )
    return fixture_with_sections(
        sections,
        "FIX02 đối chứng dương grid_filter: mở 0-20ms rồi một lượt lọc sau mở có render/build/place",
    )


def positive_grid_select() -> dict:
    sections = base_sections()
    sections.append(section(888, SWITCH_TAB, 21_000_000, 1_000_000))
    return fixture_with_sections(
        sections,
        "FIX02 đối chứng dương grid_select: switch 21ms sau khi open 0-20ms kết thúc",
    )


def invoke_main(argv: list[str]) -> tuple[int, str, str]:
    out = io.StringIO()
    err = io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = r3.main(argv)
    return code, out.getvalue(), err.getvalue()


def sections_csv_for(data: dict) -> str:
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow(
        ["id", "ts", "dur", "name", "parent_id", "track_id", "thread_name", "upid", "process_name"]
    )
    for item in data["sections"]:
        thread = str(item.get("thread", "main:1"))
        if ":" in thread:
            thread_name, track_id = thread.rsplit(":", 1)
        else:
            thread_name, track_id = thread, "1"
        writer.writerow(
            [
                item["id"],
                item["ts_ns"],
                item["dur_ns"],
                item["name"],
                item.get("parent_id", 0),
                track_id,
                thread_name,
                100,
                "com.example.webedge",
            ]
        )
    return buf.getvalue()


def analyze_csv_fixture(data: dict, scenario: str) -> tuple[dict, int]:
    csv_text = sections_csv_for(data)

    def fake_processor(_tool: str, sql_path: Path, _trace: Path, timeout: int = 120) -> str:
        if sql_path == r3.SECTIONS_SQL:
            return csv_text
        if sql_path == r3.FRAME_SUMMARY_SQL:
            return FRAMES_CSV
        raise AssertionError(f"Unexpected SQL: {sql_path}")

    with tempfile.TemporaryDirectory(prefix="summit-r3-fix02-csv-") as tmp:
        trace = Path(tmp) / "fake.pftrace"
        trace.write_bytes(b"fake-trace-for-parser-only")
        with mock.patch.object(r3, "resolve_trace_processor", return_value="fake"), mock.patch.object(
            r3, "_run_trace_processor", side_effect=fake_processor
        ):
            return r3.analyze_trace_path(trace, scenario)


class Fix02P0TracerBoundarySourceTests(unittest.TestCase):
    """P0: TabManager mặc định no-op trên JVM, production nối Android tracer tại khởi tạo thật."""

    def test_tab_manager_default_noop_and_android_wiring(self) -> None:
        source = r3.scan_source_markers()
        self.assertTrue(source["ok"], source)
        self.assertTrue(source["tracer_helper_ok"])
        self.assertTrue(source["tab_manager_jvm_tracer_ok"])
        self.assertTrue(source["tab_manager_android_wiring_ok"])
        self.assertTrue(source["tab_manager_production_constructors_ok"])
        self.assertEqual(
            set(source["tab_manager_traced_markers"]),
            set(CAPTURE_MARKERS)
            | {
                "Summit attach restored tabs",
                "Summit switch active tab",
            },
        )
        self.assertEqual(len(source["tab_manager_traced_markers"]), 7)

        tab_text = (r3.APP_MAIN / "TabManager.kt").read_text(encoding="utf-8", errors="replace")
        self.assertIn(
            "private val tracer: BrowserStartupTracer = NoOpBrowserStartupTracer",
            tab_text,
        )
        self.assertNotIn("Trace.", tab_text)
        self.assertNotIn('browserStartupTrace("', tab_text)
        for marker in source["tab_manager_traced_markers"]:
            self.assertIn(f'browserStartupTrace(tracer, "{marker}")', tab_text)

        helper_text = (r3.APP_MAIN / "BrowserStartupTrace.kt").read_text(
            encoding="utf-8", errors="replace"
        )
        self.assertIn("interface BrowserStartupTracer", helper_text)
        self.assertIn("object NoOpBrowserStartupTracer : BrowserStartupTracer", helper_text)
        self.assertIn("object AndroidBrowserStartupTracer : BrowserStartupTracer", helper_text)
        self.assertIn("override fun isEnabled(): Boolean = false", helper_text)
        self.assertIn("override fun isEnabled(): Boolean = Trace.isEnabled()", helper_text)

        session_text = (r3.APP_MAIN / "BrowserTabSession.kt").read_text(
            encoding="utf-8", errors="replace"
        )
        self.assertIn("val tabs = TabManager(onTabRemoved, AndroidBrowserStartupTracer)", session_text)


class Fix02GridOpenScopeTests(unittest.TestCase):
    def test_shifted_capture_outside_open_is_rejected_synthetic_and_cli(self) -> None:
        fixture = counterexample_grid_open_outside()
        result, code = r3.analyze_synthetic_data(copy.deepcopy(fixture), "grid_open")
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
        self.assertEqual(result["status"], "INCOMPLETE_MISSING_MARKERS")
        for marker in CAPTURE_MARKERS:
            self.assertIn(marker, result["missing_markers"])
        self.assertNotIn(OPEN_GRID, result["missing_markers"])
        self.assertNotIn(GRID_RESULT_MARKERS[0], result["missing_markers"])
        self.assertTrue(result.get("validation_issues"))

        with tempfile.TemporaryDirectory(prefix="summit-r3-fix02-cli-") as tmp:
            tmp_path = Path(tmp)
            input_path = tmp_path / "grid_open_capture_outside.json"
            input_path.write_text(json.dumps(fixture, ensure_ascii=False), encoding="utf-8")
            cli_code, out, err = invoke_main(
                [
                    "analyze",
                    "--input",
                    str(input_path),
                    "--scenario",
                    "grid_open",
                    "--out-root",
                    str(tmp_path / "runs"),
                    "--label",
                    "grid_open_capture_outside",
                ]
            )
            self.assertEqual(cli_code, r3.EXIT_MISSING_MARKERS, (out, err))
            self.assertIn("STATUS=INCOMPLETE_MISSING_MARKERS", out)
            self.assertTrue(err.strip())
            run_dir = Path(
                [line for line in out.splitlines() if line.startswith("RUN_DIR=")][0].split("=", 1)[1]
            )
            summary = json.loads((run_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(summary["status"], "INCOMPLETE_MISSING_MARKERS")
            self.assertTrue(summary.get("validation_issues"))

    def test_marker_after_root_or_other_track_cannot_fill_missing(self) -> None:
        for label, mutate in (
            (
                "after_root",
                lambda item: item.update({"ts_ns": 100_000_000, "dur_ns": 1_000_000}),
            ),
            (
                "other_track",
                lambda item: item.update({"thread": "worker:2"}),
            ),
        ):
            with self.subTest(label=label):
                sections = base_sections()
                place = next(item for item in sections if item["name"] == "Summit place tab cards")
                mutate(place)
                fixture = fixture_with_sections(
                    sections,
                    f"FIX02 missing place: {label}",
                )
                result, code = r3.analyze_synthetic_data(fixture, "grid_open")
                self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
                self.assertIn("Summit place tab cards", result["missing_markers"])
                self.assertTrue(result.get("validation_issues"))

    def test_positive_open_with_stray_excludes_stray_from_operation_stats(self) -> None:
        fixture = positive_grid_open_with_stray()
        result, code = r3.analyze_synthetic_data(fixture, "grid_open")
        self.assertEqual(code, 0, result)
        self.assertEqual(result["status"], "OK")
        whole = result["sections"]
        operation = result["operation_sections"]
        assert operation is not None

        self.assertEqual(whole["total_sections"], 11)
        self.assertEqual(whole["by_marker"]["Summit render tab cards"]["count"], 2)
        self.assertEqual(whole["by_marker"]["Summit thumbnail web.draw"]["count"], 2)
        self.assertAlmostEqual(whole["total_inclusive_ms"], 58.4)

        self.assertEqual(operation["total_sections"], 9)
        self.assertEqual(operation["by_marker"]["Summit render tab cards"]["count"], 1)
        self.assertEqual(operation["by_marker"]["Summit thumbnail web.draw"]["count"], 1)
        self.assertAlmostEqual(operation["total_inclusive_ms"], 47.9)
        self.assertNotIn("worker:2", operation["by_marker"]["Summit thumbnail web.draw"]["threads"])

        scope = result["operation_scope"]
        self.assertEqual(scope["status"], "AVAILABLE")
        self.assertEqual(scope["track"], "main:1")
        self.assertEqual([span["role"] for span in scope["spans"]], ["open"])
        self.assertEqual(scope["spans"][0]["start_ns"], 0.0)
        self.assertEqual(scope["spans"][0]["end_ns"], 20_000_000.0)

        notes = " ".join(result.get("notes") or [])
        self.assertIn("toàn bộ trace", notes)
        self.assertIn("FrameTimeline", notes)
        self.assertIn("operation_sections", notes)
        markdown = r3.render_summary_markdown(result)
        self.assertIn("toàn bộ trace", markdown)
        self.assertIn("operation_sections", markdown)
        self.assertIn("không phải độ trễ", markdown)

        with tempfile.TemporaryDirectory(prefix="summit-r3-fix02-out-") as tmp:
            run_dir = Path(tmp) / "run"
            r3.write_analysis_outputs(run_dir, result)
            self.assertTrue((run_dir / "operation_sections.csv").is_file())
            with (run_dir / "operation_sections.csv").open(encoding="utf-8", newline="") as handle:
                rows = list(csv.DictReader(handle))
            render_rows = [row for row in rows if row["marker"] == "Summit render tab cards"]
            self.assertEqual(len(render_rows), 1)
            self.assertEqual(render_rows[0]["count"], "1")

    def test_multiple_open_roots_are_ambiguous(self) -> None:
        sections = base_sections()
        sections.append(section(999, OPEN_GRID, 100_000_000, 20_000_000))
        fixture = fixture_with_sections(sections, "FIX02 hai root mở lưới")
        result, code = r3.analyze_synthetic_data(fixture, "grid_open")
        self.assertEqual(code, r3.EXIT_AMBIGUOUS, result)
        self.assertEqual(result["status"], "AMBIGUOUS_SESSIONS")


class Fix02GridFilterScopeTests(unittest.TestCase):
    def test_filter_marker_without_result_inside_filter_root_is_rejected(self) -> None:
        fixture = counterexample_grid_filter_no_result()
        result, code = r3.analyze_synthetic_data(copy.deepcopy(fixture), "grid_filter")
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
        self.assertEqual(result["status"], "INCOMPLETE_MISSING_MARKERS")
        self.assertIn(FILTER_GRID, result.get("required_markers") or [])
        self.assertNotIn(FILTER_GRID, result["missing_markers"])
        for marker in GRID_RESULT_MARKERS:
            self.assertIn(marker, result["missing_markers"])
        self.assertTrue(result.get("validation_issues"))

        with tempfile.TemporaryDirectory(prefix="summit-r3-fix02-cli-") as tmp:
            tmp_path = Path(tmp)
            input_path = tmp_path / "grid_filter_no_result.json"
            input_path.write_text(json.dumps(fixture, ensure_ascii=False), encoding="utf-8")
            cli_code, out, err = invoke_main(
                [
                    "analyze",
                    "--input",
                    str(input_path),
                    "--scenario",
                    "grid_filter",
                    "--out-root",
                    str(tmp_path / "runs"),
                    "--label",
                    "grid_filter_no_result",
                ]
            )
            self.assertEqual(cli_code, r3.EXIT_MISSING_MARKERS, (out, err))
            self.assertTrue(err.strip())
            self.assertIn("STATUS=INCOMPLETE_MISSING_MARKERS", out)
            run_dir = Path(
                [line for line in out.splitlines() if line.startswith("RUN_DIR=")][0].split("=", 1)[1]
            )
            summary = json.loads((run_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertTrue(summary.get("validation_issues"))

    def test_positive_filter_after_open_excludes_initial_build_cost(self) -> None:
        fixture = positive_grid_filter()
        result, code = r3.analyze_synthetic_data(fixture, "grid_filter")
        self.assertEqual(code, 0, result)
        self.assertEqual(result["status"], "OK")
        whole = result["sections"]
        operation = result["operation_sections"]
        assert operation is not None

        self.assertEqual(whole["total_sections"], 13)
        self.assertEqual(whole["by_marker"]["Summit render tab cards"]["count"], 2)
        self.assertAlmostEqual(
            whole["by_marker"]["Summit render tab cards"]["total_inclusive_ms"], 14.0
        )

        self.assertEqual(operation["total_sections"], 4)
        self.assertEqual(
            set(operation["by_marker"]),
            {FILTER_GRID, *GRID_RESULT_MARKERS},
        )
        self.assertNotIn(OPEN_GRID, operation["by_marker"])
        self.assertEqual(operation["by_marker"]["Summit render tab cards"]["count"], 1)
        self.assertAlmostEqual(
            operation["by_marker"]["Summit render tab cards"]["total_inclusive_ms"], 4.0
        )
        scope = result["operation_scope"]
        self.assertEqual(scope["status"], "AVAILABLE")
        self.assertEqual(scope["track"], "main:1")
        self.assertEqual(scope["spans"][0]["role"], "filter")
        self.assertEqual(scope["spans"][0]["marker"], FILTER_GRID)
        self.assertEqual(scope["spans"][0]["start_ns"], 21_000_000.0)
        self.assertEqual(scope["spans"][0]["end_ns"], 30_000_000.0)
        self.assertIn("không gồm", scope["description"])

    def test_filter_before_open_or_other_track_is_rejected(self) -> None:
        for label, filter_start, thread in (
            ("before_open", 10_000_000, "main:1"),
            ("other_track_after_open", 21_000_000, "worker:2"),
        ):
            with self.subTest(label=label):
                sections = base_sections()
                sections.extend(
                    [
                        section(10, FILTER_GRID, filter_start, 9_000_000, thread=thread),
                        section(11, "Summit render tab cards", filter_start + 1_000_000, 4_000_000, thread=thread),
                        section(12, "Summit build tab cards", filter_start + 2_000_000, 2_000_000, thread=thread),
                        section(13, "Summit place tab cards", filter_start + 6_000_000, 1_000_000, thread=thread),
                    ]
                )
                fixture = fixture_with_sections(sections, f"FIX02 filter {label}")
                result, code = r3.analyze_synthetic_data(fixture, "grid_filter")
                self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
                self.assertNotEqual(result["status"], "OK")
                self.assertIn(FILTER_GRID, result["missing_markers"])
                for marker in GRID_RESULT_MARKERS:
                    self.assertIn(marker, result["missing_markers"])

    def test_filter_without_render_inside_filter_root_uses_scope(self) -> None:
        sections = base_sections()
        sections.extend(
            [
                section(10, FILTER_GRID, 21_000_000, 9_000_000),
                section(11, "Summit build tab cards", 22_000_000, 2_000_000),
                section(12, "Summit place tab cards", 27_000_000, 1_000_000),
            ]
        )
        fixture = fixture_with_sections(sections, "FIX02 filter thiếu render trong root lọc")
        result, code = r3.analyze_synthetic_data(fixture, "grid_filter")
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
        self.assertEqual(result["missing_markers"], ["Summit render tab cards"])
        self.assertTrue(result.get("validation_issues"))

    def test_multiple_filter_rounds_are_ambiguous(self) -> None:
        sections = base_sections()
        sections.extend(
            [
                section(10, FILTER_GRID, 21_000_000, 4_000_000),
                section(11, "Summit render tab cards", 21_500_000, 2_000_000),
                section(12, "Summit build tab cards", 21_600_000, 1_000_000),
                section(13, "Summit place tab cards", 23_500_000, 500_000),
                section(14, FILTER_GRID, 26_000_000, 4_000_000),
                section(15, "Summit render tab cards", 26_500_000, 2_000_000),
                section(16, "Summit build tab cards", 26_600_000, 1_000_000),
                section(17, "Summit place tab cards", 28_500_000, 500_000),
            ]
        )
        fixture = fixture_with_sections(sections, "FIX02 hai lượt lọc sau mở")
        result, code = r3.analyze_synthetic_data(fixture, "grid_filter")
        self.assertEqual(code, r3.EXIT_AMBIGUOUS, result)
        self.assertEqual(result["status"], "AMBIGUOUS_SESSIONS")
        self.assertIn("filter", (result.get("error") or {}).get("message", "").lower())


class Fix02GridSelectScopeTests(unittest.TestCase):
    def test_switch_before_open_is_rejected_synthetic_and_cli(self) -> None:
        fixture = counterexample_grid_select_before_open()
        result, code = r3.analyze_synthetic_data(copy.deepcopy(fixture), "grid_select")
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
        self.assertEqual(result["status"], "INCOMPLETE_MISSING_MARKERS")
        self.assertEqual(result["missing_markers"], [SWITCH_TAB])
        self.assertTrue(result.get("validation_issues"))

        with tempfile.TemporaryDirectory(prefix="summit-r3-fix02-cli-") as tmp:
            tmp_path = Path(tmp)
            input_path = tmp_path / "grid_select_before_open.json"
            input_path.write_text(json.dumps(fixture, ensure_ascii=False), encoding="utf-8")
            cli_code, out, err = invoke_main(
                [
                    "analyze",
                    "--input",
                    str(input_path),
                    "--scenario",
                    "grid_select",
                    "--out-root",
                    str(tmp_path / "runs"),
                    "--label",
                    "grid_select_before_open",
                ]
            )
            self.assertEqual(cli_code, r3.EXIT_MISSING_MARKERS, (out, err))
            self.assertTrue(err.strip())
            self.assertIn("STATUS=INCOMPLETE_MISSING_MARKERS", out)
            run_dir = Path(
                [line for line in out.splitlines() if line.startswith("RUN_DIR=")][0].split("=", 1)[1]
            )
            summary = json.loads((run_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertTrue(summary.get("validation_issues"))

    def test_positive_switch_after_open_same_track(self) -> None:
        fixture = positive_grid_select()
        result, code = r3.analyze_synthetic_data(fixture, "grid_select")
        self.assertEqual(code, 0, result)
        self.assertEqual(result["status"], "OK")
        operation = result["operation_sections"]
        assert operation is not None
        self.assertEqual(operation["total_sections"], 10)
        self.assertEqual(operation["by_marker"][OPEN_GRID]["count"], 1)
        self.assertEqual(operation["by_marker"][SWITCH_TAB]["count"], 1)
        scope = result["operation_scope"]
        self.assertEqual(scope["status"], "AVAILABLE")
        self.assertEqual(scope["track"], "main:1")
        self.assertEqual([span["role"] for span in scope["spans"]], ["open", "switch"])
        self.assertEqual(scope["spans"][1]["start_ns"], 21_000_000.0)
        self.assertEqual(scope["spans"][1]["end_ns"], 22_000_000.0)

    def test_switch_at_open_end_boundary_is_accepted(self) -> None:
        sections = base_sections()
        sections.append(section(888, SWITCH_TAB, 20_000_000, 10))
        fixture = fixture_with_sections(sections, "FIX02 switch đúng mốc open kết thúc")
        result, code = r3.analyze_synthetic_data(fixture, "grid_select")
        self.assertEqual(code, 0, result)

    def test_switch_other_track_after_open_is_rejected(self) -> None:
        sections = base_sections()
        sections.append(section(888, SWITCH_TAB, 21_000_000, 1_000_000, thread="worker:2"))
        fixture = fixture_with_sections(sections, "FIX02 switch trên track khác")
        result, code = r3.analyze_synthetic_data(fixture, "grid_select")
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
        self.assertEqual(result["missing_markers"], [SWITCH_TAB])
        self.assertTrue(result.get("validation_issues"))

    def test_multiple_switch_candidates_after_open_are_ambiguous(self) -> None:
        sections = base_sections()
        sections.append(section(888, SWITCH_TAB, 21_000_000, 1_000_000))
        sections.append(section(889, SWITCH_TAB, 24_000_000, 1_000_000))
        fixture = fixture_with_sections(sections, "FIX02 hai lần switch sau mở")
        result, code = r3.analyze_synthetic_data(fixture, "grid_select")
        self.assertEqual(code, r3.EXIT_AMBIGUOUS, result)
        self.assertEqual(result["status"], "AMBIGUOUS_SESSIONS")
        self.assertIn("switch", (result.get("error") or {}).get("message", "").lower())


class Fix02SyntheticAndCsvParityTests(unittest.TestCase):
    def test_three_counterexamples_and_positive_controls_share_rule_for_csv(self) -> None:
        cases = (
            ("grid_open", counterexample_grid_open_outside, r3.EXIT_MISSING_MARKERS, CAPTURE_MARKERS),
            ("grid_filter", counterexample_grid_filter_no_result, r3.EXIT_MISSING_MARKERS, GRID_RESULT_MARKERS),
            ("grid_select", counterexample_grid_select_before_open, r3.EXIT_MISSING_MARKERS, (SWITCH_TAB,)),
        )
        for scenario, builder, expected_code, expected_missing in cases:
            with self.subTest(scenario=scenario, route="csv-negative"):
                data = builder()
                csv_result, csv_code = analyze_csv_fixture(data, scenario)
                self.assertEqual(csv_code, expected_code, csv_result)
                self.assertNotEqual(csv_result["status"], "OK")
                for marker in expected_missing:
                    self.assertIn(marker, csv_result["missing_markers"])
                self.assertTrue(csv_result.get("validation_issues"))

        positives = (
            ("grid_open", positive_grid_open_with_stray),
            ("grid_filter", positive_grid_filter),
            ("grid_select", positive_grid_select),
        )
        for scenario, builder in positives:
            with self.subTest(scenario=scenario, route="csv-positive"):
                data = builder()
                csv_result, csv_code = analyze_csv_fixture(data, scenario)
                self.assertEqual(csv_code, 0, csv_result)
                self.assertEqual(csv_result["status"], "OK")
                self.assertIsNotNone(csv_result["operation_sections"])
                self.assertEqual(csv_result["operation_scope"]["status"], "AVAILABLE")

    def test_csv_other_track_and_ambiguous_use_same_rule(self) -> None:
        sections = base_sections()
        sections.append(section(888, SWITCH_TAB, 21_000_000, 1_000_000, thread="worker:2"))
        result, code = analyze_csv_fixture(
            fixture_with_sections(sections, "FIX02 CSV switch track khác"), "grid_select"
        )
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS, result)
        self.assertEqual(result["missing_markers"], [SWITCH_TAB])

        sections = base_sections()
        sections.append(section(888, SWITCH_TAB, 21_000_000, 1_000_000))
        sections.append(section(889, SWITCH_TAB, 24_000_000, 1_000_000))
        result2, code2 = analyze_csv_fixture(
            fixture_with_sections(sections, "FIX02 CSV nhiều switch"), "grid_select"
        )
        self.assertEqual(code2, r3.EXIT_AMBIGUOUS, result2)
        self.assertEqual(result2["status"], "AMBIGUOUS_SESSIONS")


if __name__ == "__main__":
    unittest.main(verbosity=2)
