#!/usr/bin/env python3
"""Kiểm thử hồi quy FIX01 cho công cụ/marker Summit R3.0.

Các ca trong tệp này tái hiện sáu nhóm phản ví dụ của review FIX01.  Toàn bộ
fixture synthetic được dán nhãn SYNTHETIC_NOT_ANDROID, không phải số đo Android.
"""

from __future__ import annotations

import contextlib
import csv
import io
import json
import os
import sqlite3
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import summit_r3 as r3  # noqa: E402

FIXTURES = HERE / "fixtures"
COLD_DISK_FIXTURE = FIXTURES / "synthetic_restore_cold_disk.json"
VALID_FIXTURE = FIXTURES / "synthetic_valid_grid_open.json"
SWITCHER = r3.APP_MAIN / "TabSwitcherController.kt"
PERSISTENCE = r3.APP_MAIN / "TabPersistenceController.kt"
MEMORY_MARKER = "Summit restore session from memory"


def load_fixture(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def invoke_main(argv: list[str]) -> tuple[int, str, str]:
    out = io.StringIO()
    err = io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = r3.main(argv)
    return code, out.getvalue(), err.getvalue()


def _section(
    sid: int,
    name: str,
    start_ms: int,
    dur_ms: int,
    parent: int | None = None,
    thread: str = "main:1",
) -> dict:
    item = {
        "id": sid,
        "name": name,
        "ts_ns": start_ms * 1_000_000,
        "dur_ns": dur_ms * 1_000_000,
        "thread": thread,
    }
    if parent is not None:
        item["parent_id"] = parent
    return item


def restore_sections(
    branch: str | None,
    *,
    one_time: bool = False,
) -> list[dict]:
    """Dựng fixture restore hợp lệ cho nhánh disk/memory/both/None."""
    sections = [
        _section(1, "Summit browser bootstrap", 0, 80),
        _section(2, "Summit open Store", 1, 1, 1),
        _section(3, "Summit filter initialization", 2, 8, 1),
    ]
    next_id = 4
    if one_time:
        sections.extend(
            [
                _section(next_id, "Summit filter load domain files", 3, 3, 3),
                _section(next_id + 1, "Summit filter initialize site identity", 6, 4, 3),
                _section(next_id + 2, "Summit PSL platform read", 6, 1, next_id + 1),
                _section(next_id + 3, "Summit PSL index read", 7, 2, next_id + 1),
            ]
        )
        next_id += 4
    restore_root = next_id
    sections.append(_section(restore_root, "Summit restore tab session", 11, 20, 1))
    next_id += 1
    sections.append(_section(next_id, "Summit pending snapshot lookup", 11, 1, restore_root))
    next_id += 1
    if branch in ("disk", "both"):
        disk = next_id
        sections.append(_section(disk, "Summit restore session from disk", 12, 6, restore_root))
        next_id += 1
        tabs = next_id
        sections.append(_section(tabs, "Summit load saved tabs", 12, 4, disk))
        next_id += 1
        sections.append(_section(next_id, "Summit read saved tabs metadata", 12, 2, tabs))
        next_id += 1
        sections.append(_section(next_id, "Summit load tab groups", 16, 1, disk))
        next_id += 1
    if branch in ("memory", "both"):
        memory = next_id
        sections.append(_section(memory, MEMORY_MARKER, 18, 2, restore_root))
        next_id += 1
        sections.append(_section(next_id, "Summit attach restored tabs", 18, 2, memory))
        next_id += 1
    elif branch in ("disk", "both"):
        sections.append(_section(next_id, "Summit attach restored tabs", 18, 2, restore_root))
        next_id += 1
    else:
        sections.append(_section(next_id, "Summit attach restored tabs", 18, 2, restore_root))
        next_id += 1
    sections.append(_section(next_id, "Summit root and controllers", 32, 8, 1))
    next_id += 1
    sections.append(_section(next_id, "Summit initial navigation", 41, 6, 1))
    return sections


def synthetic_payload(sections: list[dict]) -> dict:
    return {
        "format": "summit-r3-synthetic-v1",
        "synthetic": True,
        "sections": sections,
    }


def sections_csv_fixture() -> str:
    fixture = load_fixture(VALID_FIXTURE)
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow(["id", "ts", "dur", "name", "parent_id", "track_id", "thread_name", "upid", "process_name"])
    for item in fixture["sections"]:
        writer.writerow(
            [
                item["id"],
                item["ts_ns"],
                item["dur_ns"],
                item["name"],
                item.get("parent_id", 0),
                1,
                "main",
                100,
                "com.example.webedge",
            ]
        )
    return buf.getvalue()


FRAMES_HEADER = (
    "surface_frames,classified_frames,janky_frames,deadline_missed_frames,"
    "jank_percent,p50_ms,p90_ms,p95_ms,p99_ms,longest_ms\n"
)
FRAMES_CSV = FRAMES_HEADER + "3,2,1,1,50.0,18.0,22.0,22.0,22.0,22.0\n"


def fake_processor_outputs(sections_csv: str, frames_csv: str = FRAMES_CSV):
    def fake(_tool: str, sql_path: Path, _trace: Path, timeout: int = 120) -> str:
        if sql_path == r3.SECTIONS_SQL:
            return sections_csv
        if sql_path == r3.FRAME_SUMMARY_SQL:
            return frames_csv
        raise AssertionError(f"Unexpected SQL: {sql_path}")

    return fake


class Fix01RestoreTests(unittest.TestCase):
    def test_positive_memory_marker_and_branch_classification(self) -> None:
        self.assertIn(MEMORY_MARKER, r3.EXPECTED_MARKERS)
        self.assertIn(MEMORY_MARKER, r3.MEMORY_RESTORE_MARKERS)
        persistence_text = PERSISTENCE.read_text(encoding="utf-8", errors="replace")
        self.assertIn(f'browserStartupTrace("{MEMORY_MARKER}")', persistence_text)
        source = r3.scan_source_markers()
        self.assertIn(MEMORY_MARKER, source["static_markers"])
        self.assertTrue(source.get("restore_branch_markers_ok"))
        self.assertTrue(source["ok"], source)

        cold = load_fixture(COLD_DISK_FIXTURE)
        result, code = r3.analyze_synthetic_data(cold, "cold_startup_disk")
        self.assertEqual(code, 0, result)
        self.assertEqual(result["status"], "OK")

        memory_from_cold, memory_code = r3.analyze_synthetic_data(cold, "activity_recreate_memory")
        self.assertNotEqual(memory_code, 0)
        self.assertNotEqual(memory_from_cold["status"], "OK")
        self.assertIn(MEMORY_MARKER, memory_from_cold["missing_markers"])

        disk_from_cold, disk_code = r3.analyze_synthetic_data(cold, "activity_recreate_disk")
        self.assertNotEqual(disk_code, 0)
        self.assertNotEqual(disk_from_cold["status"], "OK")
        self.assertIn("Summit filter load domain files", disk_from_cold["unexpected_markers"])

        disk_fixture = synthetic_payload(restore_sections("disk", one_time=False))
        disk_ok, disk_ok_code = r3.analyze_synthetic_data(disk_fixture, "activity_recreate_disk")
        self.assertEqual(disk_ok_code, 0, disk_ok)
        self.assertEqual(disk_ok["status"], "OK")
        disk_as_memory, disk_as_memory_code = r3.analyze_synthetic_data(disk_fixture, "activity_recreate_memory")
        self.assertNotEqual(disk_as_memory_code, 0)
        self.assertNotEqual(disk_as_memory["status"], "OK")
        self.assertIn(MEMORY_MARKER, disk_as_memory["missing_markers"])
        self.assertIn("Summit restore session from disk", disk_as_memory["unexpected_markers"])

        memory_fixture = synthetic_payload(restore_sections("memory", one_time=False))
        memory_ok, memory_ok_code = r3.analyze_synthetic_data(memory_fixture, "activity_recreate_memory")
        self.assertEqual(memory_ok_code, 0, memory_ok)
        self.assertEqual(memory_ok["status"], "OK")
        memory_as_disk, memory_as_disk_code = r3.analyze_synthetic_data(memory_fixture, "activity_recreate_disk")
        self.assertNotEqual(memory_as_disk_code, 0)
        self.assertNotEqual(memory_as_disk["status"], "OK")
        self.assertIn("Summit restore session from disk", memory_as_disk["missing_markers"])
        self.assertIn(MEMORY_MARKER, memory_as_disk["unexpected_markers"])

        both_fixture = synthetic_payload(restore_sections("both", one_time=False))
        for scenario in ("activity_recreate_disk", "activity_recreate_memory"):
            mixed_result, mixed_code = r3.analyze_synthetic_data(both_fixture, scenario)
            self.assertNotEqual(mixed_code, 0, scenario)
            self.assertNotEqual(mixed_result["status"], "OK", scenario)
            self.assertTrue(mixed_result["unexpected_markers"], scenario)

        missing_fixture = synthetic_payload(restore_sections(None, one_time=False))
        for scenario, marker in (
            ("activity_recreate_disk", "Summit restore session from disk"),
            ("activity_recreate_memory", MEMORY_MARKER),
        ):
            missing_result, missing_code = r3.analyze_synthetic_data(missing_fixture, scenario)
            self.assertNotEqual(missing_code, 0, scenario)
            self.assertIn(marker, missing_result["missing_markers"])

    def test_multi_session_ambiguous_and_outside_marker_not_reused(self) -> None:
        sections = restore_sections("disk", one_time=False)
        # Phiên restore thứ hai chỉ có marker nhánh RAM; gộp toàn trace sẽ đánh lừa bộ kiểm tra.
        restore_root = next(item["id"] for item in sections if item["name"] == "Summit restore tab session")
        next_id = max(item["id"] for item in sections) + 1
        sections.append(_section(next_id, "Summit restore tab session", 50, 15, 1))
        sections.append(_section(next_id + 1, MEMORY_MARKER, 52, 5, next_id))
        sections.append(_section(next_id + 2, "Summit attach restored tabs", 58, 2, next_id + 1))
        # Mở rộng bootstrap để chứa phiên thứ hai.
        sections[0]["dur_ns"] = 80_000_000
        fixture = synthetic_payload(sections)
        for scenario in ("activity_recreate_memory", "activity_recreate_disk"):
            result, code = r3.analyze_synthetic_data(fixture, scenario)
            self.assertNotEqual(code, 0, (scenario, result))
            self.assertEqual(result["status"], "AMBIGUOUS_SESSIONS", result)
            self.assertEqual(code, r3.EXIT_AMBIGUOUS, result)

        # Một phiên restore nhưng marker nhánh RAM nằm ngoài khoảng phiên: không được ghép vào.
        outside = restore_sections("memory", one_time=False)
        memory_id = next(item["id"] for item in outside if item["name"] == MEMORY_MARKER)
        memory_item = next(item for item in outside if item["id"] == memory_id)
        attach_item = next(item for item in outside if item["name"] == "Summit attach restored tabs")
        # Đưa attach ra ngoài marker RAM và đưa marker RAM ra ngoài phiên restore.
        attach_item["parent_id"] = None
        attach_item["ts_ns"] = 70_000_000
        attach_item["dur_ns"] = 1_000_000
        memory_item["parent_id"] = None
        memory_item["ts_ns"] = 72_000_000
        memory_item["dur_ns"] = 1_000_000
        outside[0]["dur_ns"] = 80_000_000
        outside_fixture = synthetic_payload(outside)
        result, code = r3.analyze_synthetic_data(outside_fixture, "activity_recreate_memory")
        self.assertNotEqual(code, 0, result)
        self.assertNotEqual(result["status"], "OK")
        self.assertIn(MEMORY_MARKER, result["missing_markers"])


class Fix01CsvTests(unittest.TestCase):
    def test_parse_sections_csv_requires_columns_and_valid_values(self) -> None:
        valid_zero = (
            "id,ts,dur,name,parent_id,track_id,thread_name,upid,process_name\n"
            "1,0,0,Summit open tab grid,0,3,main,100,com.example.webedge\n"
        )
        parsed = r3.parse_sections_csv(valid_zero)
        self.assertEqual(len(parsed), 1)
        self.assertEqual(parsed[0]["ts_ns"], 0.0)
        self.assertEqual(parsed[0]["dur_ns"], 0.0)
        self.assertEqual(parsed[0]["thread"], "main:3")

        bad_csvs = {
            "only_name_track": "name,track_id\nSummit open tab grid,55\n",
            "missing_id": "ts,dur,name,parent_id,track_id,thread_name\n0,10,Summit open tab grid,0,1,main\n",
            "missing_ts": "id,dur,name,parent_id,track_id,thread_name\n1,10,Summit open tab grid,0,1,main\n",
            "missing_dur": "id,ts,name,parent_id,track_id,thread_name\n1,0,Summit open tab grid,0,1,main\n",
            "missing_parent": "id,ts,dur,name,track_id,thread_name\n1,0,10,Summit open tab grid,1,main\n",
            "missing_track": "id,ts,dur,name,parent_id,thread_name\n1,0,10,Summit open tab grid,0,main\n",
            "missing_thread": "id,ts,dur,name,parent_id,track_id\n1,0,10,Summit open tab grid,0,1\n",
            "empty_ts": "id,ts,dur,name,parent_id,track_id,thread_name\n1,,10,Summit open tab grid,0,1,main\n",
            "empty_dur": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,,Summit open tab grid,0,1,main\n",
            "empty_name": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,10,,0,1,main\n",
            "empty_parent": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,10,Summit open tab grid,,1,main\n",
            "empty_track": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,10,Summit open tab grid,0,,main\n",
            "empty_thread": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,10,Summit open tab grid,0,1,\n",
            "nan_ts": "id,ts,dur,name,parent_id,track_id,thread_name\n1,NaN,10,Summit open tab grid,0,1,main\n",
            "inf_dur": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,Infinity,Summit open tab grid,0,1,main\n",
            "float_ts": "id,ts,dur,name,parent_id,track_id,thread_name\n1,1.5,10,Summit open tab grid,0,1,main\n",
            "text_dur": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,abc,Summit open tab grid,0,1,main\n",
            "negative_ts": "id,ts,dur,name,parent_id,track_id,thread_name\n1,-1,10,Summit open tab grid,0,1,main\n",
            "negative_dur": "id,ts,dur,name,parent_id,track_id,thread_name\n1,0,-2,Summit open tab grid,0,1,main\n",
            "negative_id": "id,ts,dur,name,parent_id,track_id,thread_name\n-1,0,10,Summit open tab grid,0,1,main\n",
            "duplicate_id": (
                "id,ts,dur,name,parent_id,track_id,thread_name\n"
                "7,0,10,Summit open tab grid,0,1,main\n"
                "7,20,5,Summit render tab cards,7,1,main\n"
            ),
        }
        for label, text in bad_csvs.items():
            with self.subTest(label=label):
                with self.assertRaises(r3.AnalyzeError) as ctx:
                    r3.parse_sections_csv(text)
                self.assertEqual(ctx.exception.code, "TRACE_PARSE_ERROR", (label, ctx.exception.code))

    def test_parse_sections_csv_rejects_foreign_process_and_multiple_upids(self) -> None:
        header = "id,ts,dur,name,parent_id,track_id,thread_name,upid,process_name\n"
        foreign = header + "1,0,10,Summit open tab grid,0,1,main,200,com.other\n"
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_sections_csv(foreign)
        self.assertEqual(ctx.exception.code, "TRACE_PARSE_ERROR")

        multi_life = (
            header
            + "1,0,10,Summit open tab grid,0,1,main,100,com.example.webedge\n"
            + "2,20,10,Summit render tab cards,0,1,main,101,com.example.webedge\n"
        )
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_sections_csv(multi_life)
        self.assertEqual(ctx.exception.code, "AMBIGUOUS_PROCESS")
        self.assertEqual(ctx.exception.exit_code, r3.EXIT_AMBIGUOUS)

    def test_cli_rejects_malformed_sections_csv_without_ok_stats(self) -> None:
        names = (
            "Summit open tab grid",
            "Summit capture active tab",
            "Summit capture thumbnail",
            "Summit allocate thumbnail bitmap",
            "Summit thumbnail web.draw",
            "Summit publish thumbnail",
            "Summit render tab cards",
            "Summit build tab cards",
            "Summit place tab cards",
        )
        bad_sections = "name,track_id\n" + "".join(f"{name},55\n" for name in names)
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix01-cli-") as tmp:
            tmp_path = Path(tmp)
            script = tmp_path / "fake_trace_processor.py"
            script.write_text(
                "#!/usr/bin/env python3\n"
                "import sys\n"
                "sql = sys.argv[2]\n"
                "if sql.endswith('sections.sql'):\n"
                f"    sys.stdout.write({bad_sections!r})\n"
                "else:\n"
                f"    sys.stdout.write({FRAMES_CSV!r})\n",
                encoding="utf-8",
            )
            script.chmod(script.stat().st_mode | stat.S_IXUSR)
            trace = tmp_path / "fake.pftrace"
            trace.write_bytes(b"not-a-real-device-trace")
            env = dict(os.environ)
            env["TRACE_PROCESSOR"] = str(script)
            out_root = tmp_path / "runs"
            with mock.patch.dict(os.environ, env, clear=False):
                code, out, err = invoke_main(
                    [
                        "analyze",
                        "--trace",
                        str(trace),
                        "--scenario",
                        "grid_open",
                        "--out-root",
                        str(out_root),
                        "--label",
                        "bad-csv",
                    ]
                )
            self.assertEqual(code, r3.EXIT_TOOL_OR_DATA_ERROR, (code, out, err))
            self.assertNotIn("STATUS=OK", out)
            self.assertIn("STATUS=TRACE_PARSE_ERROR", out)
            self.assertIn("TRACE_PARSE_ERROR", err)
            run_line = [line for line in out.splitlines() if line.startswith("RUN_DIR=")][0]
            run_dir = Path(run_line.split("=", 1)[1])
            summary = json.loads((run_dir / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(summary["status"], "TRACE_PARSE_ERROR")
            self.assertIsNone(summary["sections"])
            self.assertTrue(summary["error"])
            self.assertFalse((run_dir / "sections.csv").exists())


class Fix01PssTests(unittest.TestCase):
    def test_meminfo_rejects_multiple_samples_and_foreign_process(self) -> None:
        two_blocks = (
            "** MEMINFO in pid 100 [com.example.webedge] **\n"
            "        Native Heap     10\n"
            "           TOTAL PSS:   100   TOTAL RSS: 200\n"
            "** MEMINFO in pid 200 [com.example.webedge] **\n"
            "        Native Heap     20\n"
            "           TOTAL PSS:   200   TOTAL RSS: 400\n"
        )
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_meminfo_text(two_blocks)
        self.assertEqual(ctx.exception.code, "MEMINFO_MULTIPLE_SAMPLES")

        unheaded_two = (
            "        Native Heap     10\n"
            "           TOTAL PSS:   100\n"
            "        Native Heap     20\n"
            "           TOTAL PSS:   200\n"
        )
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_meminfo_text(unheaded_two)
        self.assertEqual(ctx.exception.code, "MEMINFO_MULTIPLE_SAMPLES")

        wrong_process = (
            "** MEMINFO in pid 100 [com.example.webedge:renderer] **\n"
            "        Native Heap     999\n"
            "           TOTAL PSS:   100\n"
        )
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_meminfo_text(wrong_process)
        self.assertEqual(ctx.exception.code, "MEMINFO_PROCESS_MISMATCH")

        single = (
            "** MEMINFO in pid 100 [com.example.webedge] **\n"
            "        Native Heap  42,000\n"
            "        Dalvik Heap  12.500\n"
            "           TOTAL PSS:   120,000   TOTAL RSS: 150000\n"
        )
        values, heaps = r3.parse_meminfo_text(single)
        self.assertEqual(values, [120000])
        self.assertEqual(heaps, {"Native Heap": 42000, "Dalvik Heap": 12500})

        missing_heap_values, missing_heap = r3.parse_meminfo_text("TOTAL PSS: 100,000\n")
        self.assertEqual(missing_heap_values, [100000])
        self.assertEqual(missing_heap, {})

    def test_analyze_trace_path_rejects_multiple_meminfo_samples(self) -> None:
        sections_csv = sections_csv_fixture()
        two_blocks = (
            "** MEMINFO in pid 100 [com.example.webedge] **\n"
            "        Native Heap     10\n"
            "           TOTAL PSS:   100\n"
            "** MEMINFO in pid 101 [com.example.webedge] **\n"
            "        Native Heap     20\n"
            "           TOTAL PSS:   200\n"
        )
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix01-pss-") as tmp:
            tmp_path = Path(tmp)
            trace = tmp_path / "fake.pftrace"
            trace.write_bytes(b"fake")
            meminfo = tmp_path / "two_samples.txt"
            meminfo.write_text(two_blocks, encoding="utf-8")
            with mock.patch.object(r3, "resolve_trace_processor", return_value="fake"), mock.patch.object(
                r3, "_run_trace_processor", side_effect=fake_processor_outputs(sections_csv)
            ):
                result, code = r3.analyze_trace_path(trace, "grid_open", meminfo_paths=[meminfo])
            self.assertEqual(code, r3.EXIT_TOOL_OR_DATA_ERROR)
            self.assertEqual(result["status"], "MEMINFO_MULTIPLE_SAMPLES")
            self.assertIsNone(result["sections"])
            self.assertIsNone(result["pss"])
            self.assertEqual(result["error"]["code"], "MEMINFO_MULTIPLE_SAMPLES")

    def test_analyze_trace_path_keeps_heap_with_own_sample_per_file(self) -> None:
        sections_csv = sections_csv_fixture()
        sample_one = "Native Heap 10\nTOTAL PSS: 100\n"
        sample_two = "Native Heap 20\nTOTAL PSS: 200\n"
        sample_three = "TOTAL PSS: 250\n"
        with tempfile.TemporaryDirectory(prefix="summit-r3-fix01-pss-files-") as tmp:
            tmp_path = Path(tmp)
            trace = tmp_path / "fake.pftrace"
            trace.write_bytes(b"fake")
            mem_a = tmp_path / "a.txt"
            mem_b = tmp_path / "b.txt"
            mem_c = tmp_path / "c.txt"
            mem_a.write_text(sample_one, encoding="utf-8")
            mem_b.write_text(sample_two, encoding="utf-8")
            mem_c.write_text(sample_three, encoding="utf-8")
            with mock.patch.object(r3, "resolve_trace_processor", return_value="fake"), mock.patch.object(
                r3, "_run_trace_processor", side_effect=fake_processor_outputs(sections_csv)
            ):
                result, code = r3.analyze_trace_path(
                    trace, "grid_open", meminfo_paths=[mem_a, mem_b, mem_c]
                )
            self.assertEqual(code, 0, result)
            assert result["pss"] is not None
            self.assertEqual(result["pss"]["sample_count"], 3)
            self.assertEqual(result["pss"]["heap_latest_kb"], {})
            self.assertTrue(any("thiếu các dòng heap" in w for w in result["warnings"]))
            samples = result["pss_samples"]
            self.assertEqual(samples[0]["pss_kb"], 100.0)
            self.assertEqual(samples[0]["heaps_kb"], {"Native Heap": 10})
            self.assertEqual(samples[1]["pss_kb"], 200.0)
            self.assertEqual(samples[1]["heaps_kb"], {"Native Heap": 20})
            self.assertEqual(samples[2]["pss_kb"], 250.0)
            self.assertEqual(samples[2]["heaps_kb"], {})


class Fix01ScopeTests(unittest.TestCase):
    def test_sections_sql_filters_exact_process_and_track(self) -> None:
        sql = r3.SECTIONS_SQL.read_text(encoding="utf-8")
        with sqlite3.connect(":memory:") as db:
            db.executescript(
                """
                CREATE TABLE process(upid INTEGER, pid INTEGER, name TEXT);
                CREATE TABLE thread(utid INTEGER, tid INTEGER, name TEXT, upid INTEGER);
                CREATE TABLE thread_track(id INTEGER, utid INTEGER);
                CREATE TABLE slice(id INTEGER, ts INTEGER, dur INTEGER, name TEXT, parent_id INTEGER, track_id INTEGER);
                INSERT INTO process VALUES
                    (1, 100, 'com.example.webedge'),
                    (2, 200, 'com.other'),
                    (3, 101, 'com.example.webedge:renderer');
                INSERT INTO thread VALUES
                    (11, 100, 'main', 1),
                    (12, 200, 'other-thread', 2),
                    (13, 101, 'renderer-thread', 3);
                INSERT INTO thread_track VALUES (10, 11), (20, 12), (30, 13);
                INSERT INTO slice VALUES
                    (1, 100, 5000000, 'Summit open tab grid', 0, 10),
                    (2, 100, 9000000, 'Summit open tab grid', 0, 20),
                    (3, 100, 7000000, 'Summit open tab grid', 0, 30),
                    (4, 100, 1000000, 'NotSummit', 0, 10);
                """
            )
            db.row_factory = sqlite3.Row
            rows = [dict(row) for row in db.execute(sql).fetchall()]
        self.assertEqual(len(rows), 1, rows)
        row = rows[0]
        self.assertEqual(row["name"], "Summit open tab grid")
        self.assertEqual(row["track_id"], 10)
        self.assertEqual(row["thread_name"], "main")
        self.assertEqual(row["process_name"], "com.example.webedge")
        self.assertEqual(row["upid"], 1)

    def test_analyze_rejects_duplicate_marker_across_processes(self) -> None:
        header = "id,ts,dur,name,parent_id,track_id,thread_name,upid,process_name\n"
        rows = (
            header
            + "1,0,10000000,Summit open tab grid,0,1,main,100,com.example.webedge\n"
            + "2,0,20000000,Summit open tab grid,0,2,main,200,com.other\n"
        )
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_sections_csv(rows)
        self.assertEqual(ctx.exception.code, "TRACE_PARSE_ERROR")

        # Cùng tên process nhưng hai upid (hai vòng đời) cũng không được gộp.
        life_a = (
            header
            + "1,0,10000000,Summit open tab grid,0,1,main,100,com.example.webedge\n"
            + "2,0,20000000,Summit open tab grid,0,2,main,101,com.example.webedge\n"
        )
        with self.assertRaises(r3.AnalyzeError) as ctx:
            r3.parse_sections_csv(life_a)
        self.assertEqual(ctx.exception.code, "AMBIGUOUS_PROCESS")

    def test_scope_labels_and_exclusive_not_wall_time(self) -> None:
        fixture = load_fixture(VALID_FIXTURE)
        result, code = r3.analyze_synthetic_data(fixture, "grid_open")
        self.assertEqual(code, 0, result)
        sections = result["sections"]
        note = (sections.get("coverage_note") or "").lower()
        self.assertIn("không phải wall time", note)
        self.assertIn("nhiều thread", note)
        scope = result.get("measurement_scope") or {}
        self.assertEqual(scope.get("frames"), "WHOLE_TRACE_PROCESS_FRAMETIMELINE_NOT_PER_OPERATION_NOT_FIRST_FRAME_LATENCY")
        self.assertEqual(scope.get("sections"), "PER_MARKER_SECTION_SUM_NOT_WALL_TIME")
        self.assertEqual(scope.get("pss"), "PER_MEMINFO_SAMPLE_ONE_FILE_PER_SAMPLE")
        notes = " ".join(result.get("notes") or [])
        self.assertIn("toàn bộ trace", notes)
        self.assertIn("không phải độ trễ chạm đến frame đầu", notes)
        markdown = r3.render_summary_markdown(result)
        self.assertIn("toàn bộ trace", markdown)
        self.assertIn("không phải độ trễ chạm đến frame đầu", markdown)

        two_threads = [
            {"id": 1, "name": "Summit swipe begin", "ts_ns": 0, "dur_ns": 5_000_000, "thread": "main"},
            {"id": 2, "name": "Summit swipe begin", "ts_ns": 0, "dur_ns": 5_000_000, "thread": "worker"},
        ]
        stats = r3.build_section_stats(two_threads)
        self.assertEqual(stats["thread_count"], 2)
        self.assertAlmostEqual(stats["total_exclusive_ms"], 10.0)
        self.assertIn("không phải wall time", stats["coverage_note"].lower())


class Fix01OpenGridAndReliabilityTests(unittest.TestCase):
    def test_open_grid_marker_wraps_capture_after_guard(self) -> None:
        text = SWITCHER.read_text(encoding="utf-8", errors="replace")
        show_idx = text.index("fun show(")
        guard_idx = text.index("if (isShowing) return", show_idx)
        open_idx = text.index('browserStartupTrace("Summit open tab grid")', show_idx)
        capture_idx = text.index("captureActiveTab()", show_idx)
        container_idx = text.index("val container = TouchWatchFrameLayout", show_idx)
        self.assertLess(guard_idx, open_idx)
        self.assertLess(open_idx, capture_idx)
        self.assertLess(capture_idx, container_idx)

        source = r3.scan_source_markers()
        self.assertTrue(source.get("open_grid_wraps_capture"))
        self.assertIn("Summit capture active tab", source["static_markers"])

        fixture = load_fixture(VALID_FIXTURE)
        sections = {item["id"]: item for item in fixture["sections"]}
        open_item = next(item for item in fixture["sections"] if item["name"] == "Summit open tab grid")
        capture_item = next(item for item in fixture["sections"] if item["name"] == "Summit capture active tab")
        self.assertEqual(capture_item.get("parent_id"), open_item["id"])
        self.assertLessEqual(open_item["ts_ns"], capture_item["ts_ns"])
        self.assertLessEqual(capture_item["ts_ns"] + capture_item["dur_ns"], open_item["ts_ns"] + open_item["dur_ns"])

        data = {
            "format": "summit-r3-synthetic-v1",
            "synthetic": True,
            "sections": [sections[open_item["id"]], sections[capture_item["id"]]],
        }
        result, _ = r3.analyze_synthetic_data(data, "generic")
        notes = " ".join(result.get("notes") or [])
        self.assertIn("show()", notes)
        self.assertIn("frame đầu tiên được trình bày", notes)
        markdown = r3.render_summary_markdown(result)
        self.assertIn("frame đầu tiên được trình bày", markdown)

    def test_p99_not_reported_reliable_when_samples_are_few(self) -> None:
        fixture = load_fixture(VALID_FIXTURE)
        frames = r3.summarize_frames(fixture["frames"])
        self.assertEqual(frames["sample_count"], 3)
        self.assertIs(frames["p99_reliable"], False)
        self.assertIsNone(frames["p99_ms"])
        self.assertEqual(frames["p99_min_samples"], r3.P99_MIN_SAMPLES)
        self.assertIn("không đủ", (frames.get("p99_note") or "").lower())
        self.assertAlmostEqual(frames["p95_ms"], 22.0)
        self.assertAlmostEqual(frames["longest_ms"], 22.0)

        many = [
            {"upid": 1, "surface_frame_token": token, "dur_ns": token * 1_000_000, "jank_type": "None"}
            for token in range(1, 101)
        ]
        reliable = r3.summarize_frames(many)
        self.assertIs(reliable["p99_reliable"], True)
        self.assertAlmostEqual(reliable["p99_ms"], 99.0)

        small_csv = r3.parse_frame_summary_csv(FRAMES_HEADER + "10,9,2,1,22.22,16.7,20.5,25.0,30.0,32.5\n")
        self.assertIs(small_csv["p99_reliable"], False)
        self.assertIsNone(small_csv["p99_ms"])
        large_csv = r3.parse_frame_summary_csv(FRAMES_HEADER + "100,99,2,1,2.02,16.7,20.5,25.0,30.0,32.5\n")
        self.assertIs(large_csv["p99_reliable"], True)
        self.assertAlmostEqual(large_csv["p99_ms"], 30.0)

        result, code = r3.analyze_synthetic_data(fixture, "grid_open")
        self.assertEqual(code, 0, result)
        markdown = r3.render_summary_markdown(result)
        p99_lines = [line for line in markdown.splitlines() if "p99" in line.lower()]
        self.assertTrue(p99_lines)
        for line in p99_lines:
            self.assertIn("không đủ", line.lower(), line)
            self.assertNotIn("22", line, line)

    def test_privacy_device_identity_and_marker_semantics(self) -> None:
        source = r3.scan_source_markers()
        self.assertEqual(source.get("unsafe_markers"), [])
        self.assertTrue(source.get("privacy_markers_static"))
        self.assertTrue(source["ok"], source)

        fixture = load_fixture(VALID_FIXTURE)
        result, code = r3.analyze_synthetic_data(fixture, "grid_open")
        self.assertEqual(code, 0, result)
        semantics = result.get("marker_semantics") or {}
        self.assertIn("Summit capture active tab", semantics.get("request", []))
        self.assertIn("Summit thumbnail web.draw", semantics.get("draw", []))
        self.assertIn("Summit publish thumbnail", semantics.get("publish", []))
        notes = " ".join(result.get("notes") or [])
        self.assertIn("web.draw", notes)
        self.assertIn("publish", notes)
        self.assertIn("ghi đĩa", notes)

        serial = "TESTONLY_SERIAL_VALUE"
        model = "TESTONLY_MODEL_VALUE"
        webview = "com.example.testonly.webview/999"

        def fake_run(cmd: list[str], timeout: int = 30) -> subprocess.CompletedProcess[str]:
            if "devices" in cmd:
                return subprocess.CompletedProcess(
                    cmd,
                    0,
                    f"List of devices attached\n{serial}\tdevice product:test model:{model}\n",
                    "",
                )
            return subprocess.CompletedProcess(cmd, 0, "", "")

        def fake_adb_shell(_adb: str, _serial: str, *args: str, timeout: int = 15) -> subprocess.CompletedProcess[str]:
            if args[:2] == ("getprop", "ro.build.version.sdk"):
                return subprocess.CompletedProcess(args, 0, "36\n", "")
            if args[:2] == ("getprop", "ro.product.model"):
                return subprocess.CompletedProcess(args, 0, model + "\n", "")
            if args[:1] == ("dumpsys",):
                return subprocess.CompletedProcess(
                    args, 0, f"Current WebView package (name, version): ({webview})\n", ""
                )
            if args[:2] == ("pm", "path"):
                return subprocess.CompletedProcess(args, 0, "package:/data/app/test/base.apk\n", "")
            return subprocess.CompletedProcess(args, 0, "", "")

        real_which = r3.shutil.which

        def fake_which(name: str) -> str | None:
            if name == "adb":
                return "adb"
            return real_which(name)

        with mock.patch.object(r3.shutil, "which", side_effect=fake_which), mock.patch.object(
            r3, "_run", side_effect=fake_run
        ), mock.patch.object(r3, "_adb_shell", side_effect=fake_adb_shell):
            report = r3.build_preflight(None, {"device"})
        self.assertTrue(report["ok"], report)
        serialized = json.dumps(report, ensure_ascii=False)
        for secret in (serial, model, webview, "device_fingerprint"):
            self.assertNotIn(secret, serialized)
        selected = report["devices"]["selected"]
        self.assertEqual(selected, {"state": "device", "app_installed": True})
        self.assertEqual(r3._sanitize_text(f"serial={serial} ok", serial), "serial=<device> ok")


if __name__ == "__main__":
    unittest.main(verbosity=2)
