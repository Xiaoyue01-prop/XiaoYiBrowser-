#!/usr/bin/env python3
"""Kiểm thử parser/CLI Summit R3.0 bằng dữ liệu tổng hợp, không cần thiết bị Android.

Các kiểm thử này chỉ xác nhận công cụ và phép tổng hợp; mọi kết quả từ fixture
được gắn nhãn SYNTHETIC_NOT_ANDROID, không phải bằng chứng hiệu năng Android.
"""

from __future__ import annotations

import contextlib
import csv
import io
import json
import os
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
MISSING_FIXTURE = FIXTURES / "synthetic_missing_grid_open.json"
EMPTY_FIXTURE = FIXTURES / "synthetic_empty.json"


def load_fixture(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def invoke_main(argv: list[str]) -> tuple[int, str, str]:
    out = io.StringIO()
    err = io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = r3.main(argv)
    return code, out.getvalue(), err.getvalue()


class SectionStatsTests(unittest.TestCase):
    def test_manual_nested_exclusive_not_double_counted(self) -> None:
        sections = [
            {"id": 1, "name": "parent", "ts_ns": 0, "dur_ns": 10_000_000, "thread": "main"},
            {"id": 2, "name": "child", "ts_ns": 2_000_000, "dur_ns": 4_000_000, "thread": "main", "parent_id": 1},
            {"id": 3, "name": "grand", "ts_ns": 3_000_000, "dur_ns": 1_000_000, "thread": "main", "parent_id": 2},
        ]
        stats = r3.build_section_stats(sections)
        self.assertEqual(stats["total_sections"], 3)
        self.assertEqual(stats["max_depth"], 3)
        self.assertEqual(stats["sibling_overlap_count"], 0)
        self.assertAlmostEqual(stats["total_inclusive_ms"], 15.0)
        self.assertAlmostEqual(stats["total_exclusive_ms"], 10.0)
        self.assertEqual(stats["by_marker"]["parent"]["count"], 1)
        self.assertAlmostEqual(stats["by_marker"]["parent"]["total_inclusive_ms"], 10.0)
        self.assertAlmostEqual(stats["by_marker"]["parent"]["total_exclusive_ms"], 6.0)
        self.assertAlmostEqual(stats["by_marker"]["child"]["total_inclusive_ms"], 4.0)
        self.assertAlmostEqual(stats["by_marker"]["child"]["total_exclusive_ms"], 3.0)
        self.assertAlmostEqual(stats["by_marker"]["grand"]["total_inclusive_ms"], 1.0)
        self.assertAlmostEqual(stats["by_marker"]["grand"]["total_exclusive_ms"], 1.0)

    def test_same_marker_percentiles_and_counts(self) -> None:
        sections = [
            {"name": "Summit swipe begin", "ts_ns": 0, "dur_ns": 5_000_000, "thread": "main"},
            {"name": "Summit swipe begin", "ts_ns": 10_000_000, "dur_ns": 7_000_000, "thread": "main"},
        ]
        stats = r3.build_section_stats(sections)
        item = stats["by_marker"]["Summit swipe begin"]
        self.assertEqual(item["count"], 2)
        self.assertAlmostEqual(item["total_inclusive_ms"], 12.0)
        self.assertAlmostEqual(item["total_exclusive_ms"], 12.0)
        self.assertAlmostEqual(item["p50_inclusive_ms"], 5.0)
        self.assertAlmostEqual(item["p95_inclusive_ms"], 7.0)
        self.assertAlmostEqual(item["max_inclusive_ms"], 7.0)
        self.assertEqual(item["threads"], ["main"])

    def test_inferred_parent_and_cross_thread_not_parent(self) -> None:
        sections = [
            {"name": "outer", "ts_ns": 0, "dur_ns": 10_000_000, "thread": "main"},
            {"name": "inner", "ts_ns": 1_000_000, "dur_ns": 2_000_000, "thread": "main"},
            {"name": "other-thread", "ts_ns": 1_000_000, "dur_ns": 2_000_000, "thread": "worker"},
        ]
        stats = r3.build_section_stats(sections)
        self.assertEqual(stats["thread_count"], 2)
        self.assertEqual(stats["max_depth"], 2)
        self.assertAlmostEqual(stats["by_marker"]["outer"]["total_exclusive_ms"], 8.0)
        self.assertAlmostEqual(stats["by_marker"]["inner"]["total_exclusive_ms"], 2.0)
        self.assertAlmostEqual(stats["by_marker"]["other-thread"]["total_exclusive_ms"], 2.0)

    def test_overlapping_siblings_are_counted_once_in_parent_exclusive(self) -> None:
        sections = [
            {"id": 1, "name": "parent", "ts_ns": 0, "dur_ns": 10_000_000, "thread": "main"},
            {"id": 2, "name": "a", "ts_ns": 0, "dur_ns": 6_000_000, "thread": "main", "parent_id": 1},
            {"id": 3, "name": "b", "ts_ns": 4_000_000, "dur_ns": 6_000_000, "thread": "main", "parent_id": 1},
        ]
        stats = r3.build_section_stats(sections)
        self.assertEqual(stats["sibling_overlap_count"], 1)
        self.assertAlmostEqual(stats["by_marker"]["parent"]["total_exclusive_ms"], 0.0)

    def test_nearest_rank_helper(self) -> None:
        values = [float(v) for v in range(1, 11)]
        self.assertIsNone(r3.nearest_rank([], 50))
        self.assertEqual(r3.nearest_rank(values, 50), 5.0)
        self.assertEqual(r3.nearest_rank(values, 90), 9.0)
        self.assertEqual(r3.nearest_rank(values, 95), 10.0)
        self.assertEqual(r3.nearest_rank([3.0], 99), 3.0)

    def test_normalize_rejects_invalid_and_stats_reject_empty(self) -> None:
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.normalize_sections("not-list")
        self.assertEqual(ctx.exception.code, "INVALID_INPUT")
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.normalize_sections([{"name": "x", "ts_ns": -1}])
        self.assertEqual(ctx.exception.code, "INVALID_INPUT")
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.build_section_stats([])
        self.assertEqual(ctx.exception.code, "EMPTY_TRACE")
        self.assertEqual(ctx.exception.exit_code, r3.EXIT_EMPTY)

    def test_parse_sections_csv_keeps_thread_and_parent(self) -> None:
        text = (
            "id,ts,dur,name,parent_id,track_id,thread_name\n"
            "7,100,200,Summit open tab grid,0,3,main\n"
            "8,120,50,Summit render tab cards,7,3,main\n"
        )
        parsed = r3.parse_sections_csv(text)
        self.assertEqual(len(parsed), 2)
        self.assertEqual(parsed[0]["thread"], "main:3")
        self.assertIsNone(parsed[0]["parent_id"])
        self.assertEqual(parsed[1]["parent_id"], "7")
        self.assertEqual(r3.parse_sections_csv(""), [])
        with self.assertRaises(r3.AnalyzeError):
            r3.parse_sections_csv("id,ts,dur\n1,2,3\n")


class FrameAndMemoryTests(unittest.TestCase):
    def test_clean_frame_summary_is_na_not_zero(self) -> None:
        empty = r3.summarize_frames(None)
        self.assertEqual(empty["sample_count"], 0)
        self.assertIsNone(empty["p50_ms"])
        self.assertIsNone(empty["jank_percent"])
        no_rows = r3.summarize_frames([])
        self.assertEqual(no_rows["surface_frames"], 0)
        self.assertIsNone(no_rows["p95_ms"])
        unknown = r3.summarize_frames([{"upid": 1, "surface_frame_token": 9, "dur_ns": 1_000_000, "jank_type": "Unknown"}])
        self.assertEqual(unknown["sample_count"], 1)
        self.assertEqual(unknown["classified_frames"], 0)
        self.assertIsNone(unknown["jank_percent"])
        self.assertAlmostEqual(unknown["p50_ms"], 1.0)

    def test_synthetic_fixture_frames_and_pss(self) -> None:
        data = load_fixture(VALID_FIXTURE)
        frames = r3.summarize_frames(data["frames"])
        self.assertEqual(frames["sample_count"], 3)
        self.assertEqual(frames["surface_frames"], 3)
        self.assertEqual(frames["classified_frames"], 2)
        self.assertEqual(frames["janky_frames"], 1)
        self.assertEqual(frames["deadline_missed_frames"], 1)
        self.assertAlmostEqual(frames["jank_percent"], 50.0)
        self.assertAlmostEqual(frames["p50_ms"], 18.0)
        self.assertAlmostEqual(frames["p90_ms"], 22.0)
        self.assertAlmostEqual(frames["p95_ms"], 22.0)
        self.assertIsNone(frames["p99_ms"])
        self.assertIs(frames["p99_reliable"], False)
        self.assertEqual(frames["p99_min_samples"], r3.P99_MIN_SAMPLES)
        self.assertIn("không đủ", frames["p99_note"].lower())
        self.assertAlmostEqual(frames["longest_ms"], 22.0)

        pss_samples = r3.normalize_pss_samples(data["pss"])
        pss = r3.summarize_pss(pss_samples)
        assert pss is not None
        self.assertEqual(pss["sample_count"], 2)
        self.assertAlmostEqual(pss["p50_kb"], 120000.0)
        self.assertAlmostEqual(pss["min_kb"], 120000.0)
        self.assertAlmostEqual(pss["max_kb"], 126500.0)
        self.assertAlmostEqual(pss["first_kb"], 120000.0)
        self.assertAlmostEqual(pss["last_kb"], 126500.0)
        self.assertAlmostEqual(pss["delta_first_to_last_kb"], 6500.0)
        self.assertEqual(pss["labels"], ["after_warmup", "after_20_cycles"])
        self.assertEqual(pss["heap_latest_kb"], {"Native Heap": 44000, "Graphics": 19000})
        self.assertIsNone(r3.summarize_pss([]))

    def test_parse_frame_summary_csv_zero_and_values(self) -> None:
        header = "surface_frames,classified_frames,janky_frames,deadline_missed_frames,jank_percent,p50_ms,p90_ms,p95_ms,p99_ms,longest_ms\n"
        zero = r3.parse_frame_summary_csv(header + "0,0,0,0,,,,,,\n")
        self.assertEqual(zero["sample_count"], 0)
        self.assertIsNone(zero["p50_ms"])
        self.assertIsNone(zero["p95_ms"])
        self.assertIsNone(zero["longest_ms"])
        self.assertIsNone(zero["jank_percent"])
        self.assertIn("N/A", zero["note"])
        values = r3.parse_frame_summary_csv(header + "10,9,2,1,22.22,16.7,20.5,25.0,30.0,32.5\n")
        self.assertEqual(values["surface_frames"], 10)
        self.assertEqual(values["classified_frames"], 9)
        self.assertEqual(values["janky_frames"], 2)
        self.assertAlmostEqual(values["jank_percent"], 22.22)
        self.assertAlmostEqual(values["p95_ms"], 25.0)
        self.assertAlmostEqual(values["longest_ms"], 32.5)
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_frame_summary_csv(header + "not-a-number,0,0,0,,,,,,\n")
        self.assertEqual(ctx.exception.code, "TRACE_PARSE_ERROR")
        with self.assertRaises(r3.AnalyzeError):
            r3.parse_frame_summary_csv("")

    def test_meminfo_parser_and_missing_is_na(self) -> None:
        sample = (
            "** MEMINFO in pid 123 [com.example.webedge] **\n"
            "                   Pss  Private  Private  Swap  SwapPss\n"
            "        Native Heap  42000    41000        0     0        0\n"
            "        Dalvik Heap  12000    11000        0     0        0\n"
            "           TOTAL PSS:   120,000   TOTAL RSS: 150000\n"
        )
        values, heaps = r3.parse_meminfo_text(sample)
        self.assertEqual(values, [120000])
        self.assertEqual(heaps["Native Heap"], 42000)
        self.assertEqual(heaps["Dalvik Heap"], 12000)
        fallback, _ = r3.parse_meminfo_text("   TOTAL    130000    1000    2000\n")
        self.assertEqual(fallback, [130000])
        self.assertEqual(r3.fmt(None), "N/A")
        self.assertEqual(r3.fmt(0.0), "0")
        self.assertEqual(r3.fmt(1.25), "1.25")


class SyntheticAnalysisTests(unittest.TestCase):
    def test_valid_fixture_manual_totals(self) -> None:
        data = load_fixture(VALID_FIXTURE)
        result, code = r3.analyze_synthetic_data(data, "grid_open")
        self.assertEqual(code, 0)
        self.assertEqual(result["status"], "OK")
        self.assertTrue(result["synthetic"])
        self.assertEqual(result["evidence_scope"], "SYNTHETIC_NOT_ANDROID")
        self.assertEqual(result["data_source"], "synthetic")
        self.assertEqual(result["missing_markers"], [])
        sections = result["sections"]
        self.assertEqual(sections["total_sections"], 9)
        self.assertEqual(sections["max_depth"], 4)
        self.assertAlmostEqual(sections["total_inclusive_ms"], 47.9)
        self.assertAlmostEqual(sections["total_exclusive_ms"], 20.0)
        expected_exclusive = {
            "Summit open tab grid": 6.0,
            "Summit capture active tab": 1.0,
            "Summit capture thumbnail": 0.6,
            "Summit allocate thumbnail bitmap": 0.8,
            "Summit thumbnail web.draw": 1.2,
            "Summit publish thumbnail": 0.4,
            "Summit render tab cards": 1.5,
            "Summit build tab cards": 7.0,
            "Summit place tab cards": 1.5,
        }
        for marker, exclusive in expected_exclusive.items():
            item = sections["by_marker"][marker]
            self.assertEqual(item["count"], 1, marker)
            self.assertAlmostEqual(item["total_exclusive_ms"], exclusive, msg=marker)
        self.assertAlmostEqual(sections["by_marker"]["Summit open tab grid"]["total_inclusive_ms"], 20.0)
        self.assertAlmostEqual(sections["by_marker"]["Summit capture active tab"]["p50_inclusive_ms"], 4.0)

    def test_missing_fixture_reports_missing_markers(self) -> None:
        result, code = r3.analyze_synthetic_data(load_fixture(MISSING_FIXTURE), "grid_open")
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS)
        self.assertEqual(result["status"], "INCOMPLETE_MISSING_MARKERS")
        self.assertEqual(len(result["missing_markers"]), 8)
        self.assertNotIn("Summit open tab grid", result["missing_markers"])
        self.assertIn("Summit render tab cards", result["missing_markers"])
        self.assertTrue(result["synthetic"])

    def test_empty_fixture_is_empty_trace(self) -> None:
        result, code = r3.analyze_synthetic_data(load_fixture(EMPTY_FIXTURE), "grid_open")
        self.assertEqual(code, r3.EXIT_EMPTY)
        self.assertEqual(result["status"], "EMPTY_TRACE")
        self.assertTrue(result["synthetic"])
        self.assertEqual(result["evidence_scope"], "SYNTHETIC_NOT_ANDROID")

    def test_wrong_format_or_synthetic_flag_rejected(self) -> None:
        base = load_fixture(VALID_FIXTURE)
        for mutate in (
            lambda d: d.update({"format": "other"}),
            lambda d: d.update({"synthetic": False}),
            lambda d: d.update({"synthetic": "true"}),
        ):
            data = json.loads(json.dumps(base))
            mutate(data)
            result, code = r3.analyze_synthetic_data(data, "grid_open")
            self.assertEqual(code, r3.EXIT_TOOL_OR_DATA_ERROR)
            self.assertEqual(result["status"], "INVALID_INPUT")
            self.assertTrue(result["synthetic"])
            self.assertEqual(result["evidence_scope"], "SYNTHETIC_NOT_ANDROID")

    def test_forbidden_marker_is_unexpected(self) -> None:
        data = {
            "format": "summit-r3-synthetic-v1",
            "synthetic": True,
            "sections": [
                {"id": 1, "name": "Summit swipe begin", "ts_ns": 0, "dur_ns": 5_000_000, "thread": "main"},
                {"id": 2, "name": "Summit swipe refresh thumbnail", "ts_ns": 1_000_000, "dur_ns": 2_000_000, "thread": "main"},
            ],
        }
        result, code = r3.analyze_synthetic_data(data, "swipe_no_target")
        self.assertEqual(code, r3.EXIT_UNEXPECTED_MARKERS)
        self.assertEqual(result["status"], "UNEXPECTED_MARKERS")
        self.assertEqual(result["unexpected_markers"], ["Summit swipe refresh thumbnail"])
        self.assertEqual(result["missing_markers"], [])

    def test_extra_required_and_invalid_data(self) -> None:
        data = load_fixture(VALID_FIXTURE)
        result, code = r3.analyze_synthetic_data(data, "grid_open", ["Summit custom missing"])
        self.assertEqual(code, r3.EXIT_MISSING_MARKERS)
        self.assertEqual(result["missing_markers"], ["Summit custom missing"])
        invalid, invalid_code = r3.analyze_synthetic_data([], "grid_open")
        self.assertEqual(invalid_code, r3.EXIT_TOOL_OR_DATA_ERROR)
        self.assertEqual(invalid["status"], "INVALID_INPUT")
        bad_sections = dict(data)
        bad_sections["sections"] = [{"name": "Summit open tab grid", "ts_ns": 0, "dur_ns": -5}]
        bad_result, bad_code = r3.analyze_synthetic_data(bad_sections, "generic")
        self.assertEqual(bad_code, r3.EXIT_TOOL_OR_DATA_ERROR)
        self.assertEqual(bad_result["status"], "INVALID_INPUT")

    def test_summary_outputs_mark_na_and_synthetic(self) -> None:
        data = {
            "format": "summit-r3-synthetic-v1",
            "synthetic": True,
            "sections": [{"id": 1, "name": "Summit open tab grid", "ts_ns": 0, "dur_ns": 1_000_000, "thread": "main"}],
        }
        result, code = r3.analyze_synthetic_data(data, "generic")
        self.assertEqual(code, 0)
        with tempfile.TemporaryDirectory(prefix="summit-r3-out-") as tmp:
            run_dir = Path(tmp) / "run"
            r3.write_analysis_outputs(run_dir, result)
            saved = json.loads((run_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertIsNone(saved["frames"]["p50_ms"])
            self.assertIsNone(saved["pss"])
            with (run_dir / "frames.csv").open(encoding="utf-8", newline="") as handle:
                row = next(csv.DictReader(handle))
            self.assertEqual(row["p50_ms"], "N/A")
            self.assertEqual(row["surface_frames"], "0")
            markdown = (run_dir / "summary.md").read_text(encoding="utf-8")
            self.assertIn("DỮ LIỆU TỔNG HỢP", markdown)
            self.assertIn("SYNTHETIC_NOT_ANDROID", markdown)
            self.assertIn("N/A (không có mẫu)", markdown)
            self.assertNotIn("p50: 0", markdown)


class CliAndDeviceRulesTests(unittest.TestCase):
    def test_help_lists_commands_and_safety(self) -> None:
        with contextlib.redirect_stdout(io.StringIO()) as out:
            with self.assertRaises(SystemExit) as ctx:
                r3.main(["--help"])
        self.assertEqual(ctx.exception.code, 0)
        help_text = out.getvalue()
        for word in ("preflight", "capture", "analyze", "SYNTHETIC_NOT_ANDROID", "--serial"):
            self.assertIn(word, help_text)

    def test_cli_valid_missing_empty_and_invalid_json(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-cli-") as tmp:
            out_root = Path(tmp) / "runs"
            code, out, _ = invoke_main([
                "analyze", "--input", str(VALID_FIXTURE), "--scenario", "grid_open",
                "--out-root", str(out_root), "--label", "valid",
            ])
            self.assertEqual(code, 0)
            run_line = [line for line in out.splitlines() if line.startswith("RUN_DIR=")][0]
            run_dir = Path(run_line.split("=", 1)[1])
            self.assertTrue(run_dir.is_dir())
            for name in ("summary.json", "summary.md", "sections.csv", "frames.csv", "pss.csv"):
                self.assertTrue((run_dir / name).is_file(), name)
            summary = json.loads((run_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(summary["status"], "OK")
            self.assertTrue(summary["synthetic"])
            self.assertEqual(summary["evidence_scope"], "SYNTHETIC_NOT_ANDROID")
            with (run_dir / "sections.csv").open(encoding="utf-8", newline="") as handle:
                self.assertEqual(len(list(csv.DictReader(handle))), 9)

            code2, out2, _ = invoke_main([
                "analyze", "--input", str(VALID_FIXTURE), "--scenario", "grid_open",
                "--out-root", str(out_root), "--label", "valid",
            ])
            self.assertEqual(code2, 0)
            run_dir2 = Path([line for line in out2.splitlines() if line.startswith("RUN_DIR=")][0].split("=", 1)[1])
            self.assertNotEqual(run_dir, run_dir2)

            code3, _, _ = invoke_main([
                "analyze", "--input", str(MISSING_FIXTURE), "--scenario", "grid_open",
                "--out-root", str(out_root),
            ])
            self.assertEqual(code3, r3.EXIT_MISSING_MARKERS)

            code4, _, _ = invoke_main([
                "analyze", "--input", str(EMPTY_FIXTURE), "--scenario", "grid_open",
                "--out-root", str(out_root),
            ])
            self.assertEqual(code4, r3.EXIT_EMPTY)

            bad_json = Path(tmp) / "bad.json"
            bad_json.write_text("{not json", encoding="utf-8")
            code5, out5, _ = invoke_main([
                "analyze", "--input", str(bad_json), "--scenario", "grid_open",
                "--out-root", str(out_root), "--label", "bad-json",
            ])
            self.assertEqual(code5, r3.EXIT_TOOL_OR_DATA_ERROR)
            bad_dir = Path([line for line in out5.splitlines() if line.startswith("RUN_DIR=")][0].split("=", 1)[1])
            bad_summary = json.loads((bad_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(bad_summary["status"], "INVALID_INPUT")
            self.assertTrue(bad_summary["synthetic"])
            self.assertEqual(bad_summary["evidence_scope"], "SYNTHETIC_NOT_ANDROID")

    def test_cli_rejects_output_inside_repo(self) -> None:
        forbidden = r3.REPO_ROOT / "tools" / "performance" / "r3" / "__must_not_be_created__"
        self.assertFalse(forbidden.exists())
        code, _, err = invoke_main([
            "analyze", "--input", str(VALID_FIXTURE), "--scenario", "grid_open",
            "--out-root", str(forbidden),
        ])
        self.assertEqual(code, r3.EXIT_TOOL_OR_DATA_ERROR)
        self.assertIn("ngoài mã nguồn", err)
        self.assertFalse(forbidden.exists())

    def test_cli_missing_trace_is_empty_trace(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-missing-") as tmp:
            code, out, _ = invoke_main([
                "analyze", "--trace", str(Path(tmp) / "missing.pftrace"),
                "--scenario", "generic", "--out-root", str(Path(tmp) / "runs"),
            ])
            self.assertEqual(code, r3.EXIT_EMPTY)
            run_dir = Path([line for line in out.splitlines() if line.startswith("RUN_DIR=")][0].split("=", 1)[1])
            summary = json.loads((run_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(summary["status"], "EMPTY_TRACE")
            self.assertFalse(summary["synthetic"])
            self.assertEqual(summary["evidence_scope"], "ANDROID_TRACE_UNAVAILABLE")

    def test_analyze_trace_path_with_mocked_trace_processor(self) -> None:
        fixture = load_fixture(VALID_FIXTURE)
        csv_buffer = io.StringIO()
        writer = csv.writer(csv_buffer)
        writer.writerow(["id", "ts", "dur", "name", "parent_id", "track_id", "thread_name"])
        for item in fixture["sections"]:
            writer.writerow([
                item["id"], item["ts_ns"], item["dur_ns"], item["name"],
                item.get("parent_id", 0), 1, "main",
            ])
        sections_csv = csv_buffer.getvalue()
        frames_csv = (
            "surface_frames,classified_frames,janky_frames,deadline_missed_frames,"
            "jank_percent,p50_ms,p90_ms,p95_ms,p99_ms,longest_ms\n"
            "3,2,1,1,50.0,18.0,22.0,22.0,22.0,22.0\n"
        )
        meminfo_a = "Native Heap 42000\nTOTAL PSS: 120000\n"
        meminfo_b = "Native Heap 42100\nTOTAL PSS: 126500\n"

        def fake_processor(_tool: str, sql_path: Path, _trace: Path, timeout: int = 120) -> str:
            if sql_path == r3.SECTIONS_SQL:
                return sections_csv
            if sql_path == r3.FRAME_SUMMARY_SQL:
                return frames_csv
            raise AssertionError(f"Unexpected SQL: {sql_path}")

        with tempfile.TemporaryDirectory(prefix="summit-r3-trace-") as tmp:
            trace = Path(tmp) / "fake.pftrace"
            trace.write_bytes(b"fake-trace-for-parser-only")
            meminfo_path_a = Path(tmp) / "meminfo_a.txt"
            meminfo_path_b = Path(tmp) / "meminfo_b.txt"
            meminfo_path_a.write_text(meminfo_a, encoding="utf-8")
            meminfo_path_b.write_text(meminfo_b, encoding="utf-8")
            with mock.patch.object(r3, "resolve_trace_processor", return_value="fake-trace-processor"), \
                    mock.patch.object(r3, "_run_trace_processor", side_effect=fake_processor):
                result, code = r3.analyze_trace_path(
                    trace, "grid_open", meminfo_paths=[meminfo_path_a, meminfo_path_b]
                )
            self.assertEqual(code, 0)
            self.assertEqual(result["status"], "OK")
            self.assertFalse(result["synthetic"])
            self.assertEqual(result["data_source"], "device_trace")
            self.assertEqual(result["evidence_scope"], "ANDROID_TRACE")
            self.assertEqual(result["missing_markers"], [])
            self.assertAlmostEqual(result["sections"]["total_inclusive_ms"], 47.9)
            self.assertEqual(result["frames"]["jank_percent"], 50.0)
            assert result["pss"] is not None
            self.assertEqual(result["pss"]["sample_count"], 2)
            self.assertEqual(result["pss"]["delta_first_to_last_kb"], 6500.0)

            def missing_processor(_tool: str, sql_path: Path, _trace: Path, timeout: int = 120) -> str:
                if sql_path == r3.SECTIONS_SQL:
                    return "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,10,Summit open tab grid,0,1,main\n"
                return frames_csv

            with mock.patch.object(r3, "resolve_trace_processor", return_value="fake"), \
                    mock.patch.object(r3, "_run_trace_processor", side_effect=missing_processor):
                missing_result, missing_code = r3.analyze_trace_path(trace, "grid_open")
            self.assertEqual(missing_code, r3.EXIT_MISSING_MARKERS)
            self.assertEqual(missing_result["status"], "INCOMPLETE_MISSING_MARKERS")
            self.assertFalse(missing_result["synthetic"])

            def empty_sections_processor(_tool: str, sql_path: Path, _trace: Path, timeout: int = 120) -> str:
                return "" if sql_path == r3.SECTIONS_SQL else frames_csv

            with mock.patch.object(r3, "resolve_trace_processor", return_value="fake"), \
                    mock.patch.object(r3, "_run_trace_processor", side_effect=empty_sections_processor):
                empty_result, empty_code = r3.analyze_trace_path(trace, "generic")
            self.assertEqual(empty_code, r3.EXIT_EMPTY)
            self.assertEqual(empty_result["status"], "EMPTY_TRACE")
            self.assertFalse(empty_result["synthetic"])

    def test_analyze_trace_path_missing_trace_processor(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-no-tp-") as tmp:
            trace = Path(tmp) / "trace.pftrace"
            trace.write_bytes(b"non-empty")
            with mock.patch.object(r3, "resolve_trace_processor", return_value=None):
                result, code = r3.analyze_trace_path(trace, "generic")
            self.assertEqual(code, r3.EXIT_TOOL_OR_DATA_ERROR)
            self.assertEqual(result["status"], "TRACE_PROCESSOR_MISSING")
            self.assertFalse(result["synthetic"])
            self.assertEqual(result["evidence_scope"], "ANDROID_TRACE_UNAVAILABLE")

    def test_device_selection_requires_explicit_serial_when_multiple(self) -> None:
        raw = (
            "List of devices attached\n"
            "* daemon not running; starting now at tcp:5037\n"
            "emulator-5554\tdevice product:sdk_gphone model:Pixel\n"
            "R58M12345\tunauthorized usb:1-1\n"
        )
        devices = r3.parse_adb_devices(raw)
        self.assertEqual([d["serial"] for d in devices], ["emulator-5554", "R58M12345"])
        with self.assertRaises(r3.SelectionError) as ctx:
            r3.select_device(devices, None)
        self.assertEqual(ctx.exception.code, "MULTIPLE_DEVICES_REQUIRE_SERIAL")
        self.assertEqual(r3.select_device(devices, "emulator-5554")["state"], "device")
        with self.assertRaises(r3.SelectionError) as ctx:
            r3.select_device(devices, "R58M12345")
        self.assertEqual(ctx.exception.code, "DEVICE_UNAVAILABLE")
        with self.assertRaises(r3.SelectionError) as ctx:
            r3.select_device(devices, "missing")
        self.assertEqual(ctx.exception.code, "DEVICE_NOT_FOUND")
        with self.assertRaises(r3.SelectionError) as ctx:
            r3.select_device([], None)
        self.assertEqual(ctx.exception.code, "NO_DEVICE")
        with self.assertRaises(r3.SelectionError) as ctx:
            r3.select_device([devices[1]], None)
        self.assertEqual(ctx.exception.code, "DEVICE_UNAVAILABLE")

    def test_preflight_missing_tools_and_inside_repo_output(self) -> None:
        with mock.patch.object(r3.shutil, "which", return_value=None), \
                mock.patch.dict(os.environ, {}, clear=True):
            code, out, err = invoke_main(["preflight", "--require", "parse"])
            self.assertEqual(code, r3.EXIT_PREFLIGHT)
            report = json.loads(out)
            self.assertEqual(report["status"], "BLOCKED")
            self.assertFalse(report["ok"])
            self.assertIn("parse:trace_processor", report["required_failures"])
            self.assertTrue(any(issue["code"] == "TRACE_PROCESSOR_MISSING" for issue in report["issues"]))
            self.assertTrue(report["source"]["ok"])
            self.assertIn("Preflight BLOCKED", err)

            code2, out2, _ = invoke_main(["preflight", "--require", "device"])
            self.assertEqual(code2, r3.EXIT_PREFLIGHT)
            report2 = json.loads(out2)
            self.assertIn("device", report2["required_failures"])
            self.assertTrue(any(issue["code"] == "ADB_MISSING" for issue in report2["issues"]))

            code3, out3, _ = invoke_main(["preflight", "--require", "capture"])
            self.assertEqual(code3, r3.EXIT_PREFLIGHT)
            report3 = json.loads(out3)
            self.assertIn("capture", report3["required_failures"])
            self.assertIn("capture:trace_processor", report3["required_failures"])

            forbidden = r3.REPO_ROOT / "tools" / "performance" / "r3" / "__preflight_should_not_exist.json"
            self.assertFalse(forbidden.exists())
            code4, _, err4 = invoke_main(["preflight", "--output", str(forbidden)])
            self.assertEqual(code4, r3.EXIT_TOOL_OR_DATA_ERROR)
            self.assertIn("ngoài mã nguồn", err4)
            self.assertFalse(forbidden.exists())

    def test_unique_run_dir_and_source_marker_scan(self) -> None:
        with tempfile.TemporaryDirectory(prefix="summit-r3-dir-") as tmp:
            root = Path(tmp) / "runs"
            first = r3.create_unique_run_dir(root, "grid open/../x")
            second = r3.create_unique_run_dir(root, "grid open/../x")
            self.assertNotEqual(first, second)
            self.assertTrue(first.is_dir() and second.is_dir())
            self.assertNotIn("/", first.name)
            self.assertFalse(r3._is_within(first, r3.REPO_ROOT))
        with self.assertRaises(r3.UsageError):
            r3.create_unique_run_dir(r3.REPO_ROOT / "should-never-create", "x")
        source = r3.scan_source_markers()
        self.assertTrue(source["ok"], source)
        self.assertEqual(source["missing_expected_markers"], [])
        self.assertEqual(source["dynamic_markers"], [])
        self.assertEqual(source["direct_summit_sections"], [])
        self.assertTrue(set(r3.EXPECTED_MARKERS).issubset(set(source["static_markers"])))
        self.assertTrue(source["helper_try_finally"])
        self.assertTrue(source["r2_edge_refresh_insets"])
        self.assertTrue(source["r2_grid_reuse_path"])
        self.assertTrue(source["r2_grid_packing"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
