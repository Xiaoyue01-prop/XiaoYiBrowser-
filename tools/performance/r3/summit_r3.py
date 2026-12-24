#!/usr/bin/env python3
"""Summit R3.0 performance baseline tooling.

This tool is intentionally read-only with respect to Android app data and
configuration.  It never installs, clears, force-stops or reconfigures a
device.  All performance numbers produced from synthetic inputs are labelled
as synthetic; device traces are only collected from an explicitly selected
test device.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import math
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path
from typing import Any


REPO_ROOT = Path(__file__).resolve().parents[3]
APP_MAIN = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "example" / "webedge"
PERFETTO_CONFIG = REPO_ROOT / "tools" / "rendering-v4" / "perfetto.pbtxt"
FRAME_SUMMARY_SQL = REPO_ROOT / "tools" / "rendering-v4" / "frame-summary.sql"
SECTIONS_SQL = Path(__file__).resolve().with_name("sections.sql")
DEFAULT_RESULTS_ROOT = REPO_ROOT.parent / "Summit-R3-runs"

EXIT_OK = 0
EXIT_PREFLIGHT = 1
EXIT_MISSING_MARKERS = 2
EXIT_EMPTY = 3
EXIT_TOOL_OR_DATA_ERROR = 4
EXIT_UNEXPECTED_MARKERS = 5
EXIT_AMBIGUOUS = 6

CAPTURE_TIMEOUT = 90
PULL_TIMEOUT = 60
CLEANUP_TIMEOUT = 15
REMOTE_TRACE_DIR = "/data/misc/perfetto-traces"

# p99 is not reported as a result when there are fewer than 100 samples.
P99_MIN_SAMPLES = 100
TARGET_PROCESS = "com.example.webedge"

SECTIONS_REQUIRED_COLUMNS = (
    "id",
    "ts",
    "dur",
    "name",
    "parent_id",
    "track_id",
    "thread_name",
)

EXPECTED_MARKERS = (
    "Summit browser bootstrap",
    "Summit open Store",
    "Summit filter initialization",
    "Summit filter load domain files",
    "Summit filter initialize site identity",
    "Summit PSL platform read",
    "Summit PSL index read",
    "Summit PSL fallback read",
    "Summit restore tab session",
    "Summit pending snapshot lookup",
    "Summit restore session from disk",
    "Summit restore session from memory",
    "Summit load saved tabs",
    "Summit read saved tabs metadata",
    "Summit load saved thumbnail",
    "Summit load tab groups",
    "Summit attach restored tabs",
    "Summit thumbnail read file",
    "Summit thumbnail get key",
    "Summit thumbnail keystore key",
    "Summit thumbnail decrypt",
    "Summit thumbnail decode bounds",
    "Summit thumbnail decode pixels",
    "Summit submit tab snapshot",
    "Summit tab writer persist",
    "Summit switch active tab",
    "Summit enqueue active tab save",
    "Summit capture active tab",
    "Summit save instance state",
    "Summit capture thumbnail",
    "Summit allocate thumbnail bitmap",
    "Summit thumbnail web.draw",
    "Summit publish thumbnail",
    "Summit swipe begin",
    "Summit swipe refresh thumbnail",
    "Summit swipe with target",
    "Summit open tab grid",
    "Summit render tab cards",
    "Summit build tab cards",
    "Summit place tab cards",
    "Summit filter tab grid",
    "Summit root and controllers",
    "Summit initial navigation",
    "Summit create tab WebView",
)

PROCESS_BOOT_MARKERS = (
    "Summit browser bootstrap",
    "Summit open Store",
    "Summit filter initialization",
    "Summit root and controllers",
    "Summit initial navigation",
    "Summit restore tab session",
)

ONE_TIME_FILTER_MARKERS = (
    "Summit filter load domain files",
    "Summit filter initialize site identity",
    "Summit PSL platform read",
    "Summit PSL index read",
)

DISK_RESTORE_MARKERS = (
    "Summit pending snapshot lookup",
    "Summit restore session from disk",
    "Summit load saved tabs",
    "Summit read saved tabs metadata",
    "Summit load tab groups",
    "Summit attach restored tabs",
)

MEMORY_RESTORE_MARKERS = (
    "Summit pending snapshot lookup",
    "Summit restore session from memory",
    "Summit attach restored tabs",
)

FILTER_ONE_TIME_SCOPE_MARKERS = ONE_TIME_FILTER_MARKERS + ("Summit PSL fallback read",)

DISK_BRANCH_ONLY_MARKERS = (
    "Summit restore session from disk",
    "Summit load saved tabs",
    "Summit read saved tabs metadata",
    "Summit load saved thumbnail",
    "Summit load tab groups",
)

MEMORY_BRANCH_ONLY_MARKERS = ("Summit restore session from memory",)
MEMORY_MARKERS = MEMORY_BRANCH_ONLY_MARKERS

MARKER_SEMANTICS: dict[str, list[str]] = {
    "request": [
        "Summit capture active tab",
        "Summit capture thumbnail",
        "Summit enqueue active tab save",
        "Summit submit tab snapshot",
    ],
    "draw": ["Summit thumbnail web.draw"],
    "publish": ["Summit publish thumbnail"],
    "persist_disk": ["Summit tab writer persist"],
}

EXCLUSIVE_SCOPE_NOTE = (
    "total_exclusive_ms là tổng exclusive cộng theo từng section/thread, KHÔNG phải wall time "
    "và không cộng exclusive nhiều thread thành thời gian tường; total_inclusive_ms chỉ là tổng thô "
    "của từng section (có thể trùng cha/con)."
)
FRAMES_SCOPE_NOTE = (
    "FrameTimeline tổng hợp toàn bộ trace của process com.example.webedge, không tách theo từng "
    "thao tác và không phải độ trễ chạm đến frame đầu."
)
OPEN_GRID_SCOPE_NOTE = (
    "Summit open tab grid bọc toàn bộ phần mở đồng bộ của TabSwitcherController.show() sau guard, "
    "gồm captureActiveTab(); post/morph/callback chạy sau khi marker đóng, không phải thời điểm "
    "frame đầu tiên được trình bày."
)
MARKER_SEMANTICS_NOTE = (
    "Phân biệt yêu cầu (capture active tab/capture thumbnail/enqueue), lời gọi vẽ web.draw, "
    "publish thumbnail vào tab trong RAM (chưa phải ghi đĩa) và ghi đĩa ở tab writer persist."
)
OPERATION_SCOPE_NOTE = (
    "`sections`/`sections.csv` vẫn là thống kê toàn bộ trace; `operation_sections`/"
    "`operation_sections.csv` chỉ cộng các section thuộc phạm vi thao tác đang xét "
    "(nếu xác định được), không gồm marker dư bên ngoài span. FrameTimeline vẫn là toàn bộ "
    "trace, không phải độ trễ của riêng thao tác."
)
GRID_OPEN_MARKER = "Summit open tab grid"
GRID_FILTER_MARKER = "Summit filter tab grid"
GRID_SWITCH_MARKER = "Summit switch active tab"
GRID_RESULT_MARKERS = (
    "Summit render tab cards",
    "Summit build tab cards",
    "Summit place tab cards",
)
GRID_SCENARIOS = ("grid_open", "grid_filter", "grid_select")

MEASUREMENT_SCOPE = {
    "frames": "WHOLE_TRACE_PROCESS_FRAMETIMELINE_NOT_PER_OPERATION_NOT_FIRST_FRAME_LATENCY",
    "sections": "PER_MARKER_SECTION_SUM_NOT_WALL_TIME",
    "pss": "PER_MEMINFO_SAMPLE_ONE_FILE_PER_SAMPLE",
}


def _measurement_scope() -> dict[str, str]:
    return dict(MEASUREMENT_SCOPE)


def _marker_semantics() -> dict[str, list[str]]:
    return {key: list(value) for key, value in MARKER_SEMANTICS.items()}


def _notes_for(
    sections: dict[str, Any] | None,
    *,
    synthetic: bool,
    operation_scope: dict[str, Any] | None = None,
) -> list[str]:
    notes = [
        EXCLUSIVE_SCOPE_NOTE,
        FRAMES_SCOPE_NOTE,
        MARKER_SEMANTICS_NOTE,
        OPERATION_SCOPE_NOTE,
    ]
    if sections and GRID_OPEN_MARKER in (sections.get("by_marker") or {}):
        notes.append(OPEN_GRID_SCOPE_NOTE)
    if operation_scope:
        description = operation_scope.get("description")
        reason = operation_scope.get("reason")
        if operation_scope.get("status") == "AVAILABLE" and description:
            notes.append(description)
        elif reason:
            notes.append(reason)
    if synthetic:
        notes.append("N/A không bao giờ được chuyển thành 0.")
    return notes

SCENARIOS: dict[str, dict[str, Any]] = {
    "generic": {
        "description": "Chỉ tổng hợp dữ liệu đã có; không kiểm tra marker bắt buộc.",
        "required": (),
    },
    "cold_startup_disk": {
        "description": "Cold start tiến trình mới đọc phiên từ đĩa; lần đầu nạp bộ lọc/PSL, chưa có snapshot chờ.",
        "required": PROCESS_BOOT_MARKERS + ONE_TIME_FILTER_MARKERS + DISK_RESTORE_MARKERS,
        "forbidden": MEMORY_BRANCH_ONLY_MARKERS,
        "scenario_root": "Summit restore tab session",
        "scoped_required": DISK_RESTORE_MARKERS,
    },
    "activity_recreate_disk": {
        "description": "Tạo lại Activity trong tiến trình đã nạp bộ lọc nhưng không còn snapshot chờ; đọc phiên từ đĩa.",
        "required": PROCESS_BOOT_MARKERS + DISK_RESTORE_MARKERS,
        "forbidden": FILTER_ONE_TIME_SCOPE_MARKERS + MEMORY_BRANCH_ONLY_MARKERS,
        "scenario_root": "Summit restore tab session",
        "scoped_required": DISK_RESTORE_MARKERS,
        "scoped_forbidden": MEMORY_BRANCH_ONLY_MARKERS,
    },
    "activity_recreate_memory": {
        "description": "Tạo lại Activity khi còn snapshot trong tiến trình; không đọc lại bộ lọc/phiên từ đĩa.",
        "required": PROCESS_BOOT_MARKERS + MEMORY_RESTORE_MARKERS,
        "forbidden": FILTER_ONE_TIME_SCOPE_MARKERS + DISK_BRANCH_ONLY_MARKERS,
        "scenario_root": "Summit restore tab session",
        "scoped_required": MEMORY_RESTORE_MARKERS,
        "scoped_forbidden": DISK_BRANCH_ONLY_MARKERS,
    },
    "grid_open": {
        "description": "Mở bảng tab lần đầu với fixture tab thường và trang giả đã hiển thị.",
        "required": (
            "Summit open tab grid",
            "Summit capture active tab",
            "Summit capture thumbnail",
            "Summit allocate thumbnail bitmap",
            "Summit thumbnail web.draw",
            "Summit publish thumbnail",
            "Summit render tab cards",
            "Summit build tab cards",
            "Summit place tab cards",
        ),
        "scenario_root": "Summit open tab grid",
    },
    "grid_filter": {
        "description": (
            "Mở bảng tab rồi lọc lại bằng truy vấn còn ít nhất một kết quả (R2 reuse path); "
            "dán truy vấn một lần vào ô lọc trống thay vì gõ nhiều lần để tránh nhiều marker lọc."
        ),
        "required": (
            "Summit open tab grid",
            "Summit filter tab grid",
            "Summit render tab cards",
            "Summit build tab cards",
            "Summit place tab cards",
        ),
        "scenario_root": "Summit open tab grid",
    },
    "grid_select": {
        "description": "Mở bảng tab rồi chọn một tab khác; marker switch active tab chỉ có khi thực sự chuyển tab.",
        "required": ("Summit open tab grid", "Summit switch active tab"),
        "scenario_root": "Summit open tab grid",
    },
    "swipe_no_target": {
        "description": "Vuốt ở tab đầu về phía không có tab đích; đường này phải tắt chụp lại thumbnail.",
        "required": ("Summit swipe begin",),
        "forbidden": (
            "Summit swipe refresh thumbnail",
            "Summit swipe with target",
            "Summit switch active tab",
            "Summit capture thumbnail",
        ),
        "scenario_root": "Summit swipe begin",
    },
    "swipe_with_target": {
        "description": "Vuốt ngang có tab đích và thả qua ngưỡng chuyển tab; không vuốt ở tab đầu.",
        "required": (
            "Summit swipe begin",
            "Summit swipe refresh thumbnail",
            "Summit swipe with target",
            "Summit switch active tab",
            "Summit capture thumbnail",
            "Summit allocate thumbnail bitmap",
            "Summit thumbnail web.draw",
            "Summit publish thumbnail",
        ),
        "scenario_root": "Summit swipe begin",
    },
    "pause_save": {
        "description": "Đưa app vào nền (onPause) trên fixture giả; không chụp màn hình hay PixelCopy.",
        "required": (
            "Summit enqueue active tab save",
            "Summit capture active tab",
            "Summit capture thumbnail",
            "Summit allocate thumbnail bitmap",
            "Summit thumbnail web.draw",
            "Summit publish thumbnail",
            "Summit submit tab snapshot",
        ),
    },
    "save_instance_state": {
        "description": "Lưu trạng thái instance (onSaveInstanceState) trên fixture giả.",
        "required": (
            "Summit save instance state",
            "Summit enqueue active tab save",
            "Summit capture active tab",
            "Summit submit tab snapshot",
        ),
    },
    "p1_pool_survey": {
        "description": "P1 khảo sát tạo/hủy WebView: dùng số lần marker Summit create tab WebView và bộ nhớ; chỉ khảo sát, không sửa pool.",
        "required": ("Summit create tab WebView",),
    },
}

REQUIRE_CHOICES = ("build", "device", "capture", "parse", "source")


class UsageError(Exception):
    pass


class SelectionError(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code


class AnalyzeError(Exception):
    def __init__(self, code: str, message: str, exit_code: int = EXIT_TOOL_OR_DATA_ERROR):
        super().__init__(message)
        self.code = code
        self.message = message
        self.exit_code = exit_code


def utc_now() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _is_within(path: Path, parent: Path) -> bool:
    try:
        path.resolve().relative_to(parent.resolve())
        return True
    except ValueError:
        return False


def ensure_outside_repo(path: Path, label: str = "thư mục kết quả") -> Path:
    resolved = path.expanduser().resolve()
    if _is_within(resolved, REPO_ROOT):
        raise UsageError(f"{label} phải nằm ngoài mã nguồn ({REPO_ROOT.name}): {resolved}")
    return resolved


def create_unique_run_dir(root: Path, label: str) -> Path:
    root = ensure_outside_repo(Path(root), "run root")
    root.mkdir(parents=True, exist_ok=True)
    safe = re.sub(r"[^A-Za-z0-9_.-]+", "-", label).strip("-.") or "run"
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    base = f"{stamp}-{safe}"
    for index in range(1000):
        name = base if index == 0 else f"{base}-{index:02d}"
        candidate = root / name
        try:
            candidate.mkdir()
        except FileExistsError:
            continue
        return candidate
    raise UsageError(f"Không tạo được thư mục lượt mới duy nhất trong {root}")


def default_results_root() -> Path:
    env = os.environ.get("SUMMIT_R3_RESULTS_DIR")
    return Path(env).expanduser() if env else DEFAULT_RESULTS_ROOT


def resolve_trace_processor() -> str | None:
    env = os.environ.get("TRACE_PROCESSOR")
    if env:
        candidate = Path(env).expanduser()
        if candidate.is_file() and os.access(candidate, os.X_OK):
            return str(candidate)
        found = shutil.which(env)
        if found:
            return found
    for name in ("trace_processor_shell", "trace_processor"):
        found = shutil.which(name)
        if found:
            return found
    return None


def _run(cmd: list[str], timeout: int = 30) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=timeout)


def _run_capture(
    cmd: list[str], config_bytes: bytes, timeout: int = CAPTURE_TIMEOUT
) -> subprocess.CompletedProcess[str]:
    proc = subprocess.run(
        cmd,
        input=config_bytes,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        timeout=timeout,
    )
    return subprocess.CompletedProcess(
        proc.args,
        proc.returncode,
        (proc.stdout or b"").decode("utf-8", errors="replace"),
        (proc.stderr or b"").decode("utf-8", errors="replace"),
    )


def scan_source_markers() -> dict[str, Any]:
    names: list[str] = []
    dynamic: list[str] = []
    direct_summit: list[str] = []
    by_file: dict[str, list[str]] = {}
    marker_pattern = re.compile(r'browserStartupTrace\(\s*(?:tracer\s*,\s*)?"([^"]*)"')
    call_pattern = re.compile(r"browserStartupTrace\(")
    literal_call_pattern = re.compile(
        r'^browserStartupTrace\(\s*(?:tracer\s*,\s*)?"[^"$\\]*"\s*\)(?:\s*\{.*)?$'
    )
    direct_pattern = re.compile(r'Trace\.beginSection\(\s*"([^"]*)"')
    if APP_MAIN.is_dir():
        for path in sorted(APP_MAIN.rglob("*.kt")):
            text = path.read_text(encoding="utf-8", errors="replace")
            for match in marker_pattern.finditer(text):
                name = match.group(1)
                if "$" in name:
                    dynamic.append(f"{path.name}: {name}")
                else:
                    names.append(name)
                    by_file.setdefault(path.name, []).append(name)
            for call in call_pattern.finditer(text):
                line_start = text.rfind("\n", 0, call.start()) + 1
                prefix = text[line_start:call.start()]
                if re.search(r"\bfun\b", prefix):
                    continue
                line_end = text.find("\n", call.end())
                line_end = len(text) if line_end < 0 else line_end
                segment = text[call.start():line_end].strip()
                if not literal_call_pattern.match(segment):
                    dynamic.append(f"{path.name}: non-literal browserStartupTrace call")
            for match in direct_pattern.finditer(text):
                section = match.group(1)
                if section.startswith("Summit "):
                    direct_summit.append(f"{path.name}: {section}")
    missing = [m for m in EXPECTED_MARKERS if m not in names]
    helper_path = APP_MAIN / "BrowserStartupTrace.kt"
    helper_text = helper_path.read_text(encoding="utf-8", errors="replace") if helper_path.is_file() else ""
    helper_ok = all(
        token in helper_text
        for token in (
            "internal inline fun <T> browserStartupTrace",
            "if (!Trace.isEnabled()) return block()",
            "Trace.beginSection(operation)",
            "try {",
            "} finally {",
            "Trace.endSection()",
        )
    )
    tracer_helper_ok = all(
        token in helper_text
        for token in (
            "interface BrowserStartupTracer",
            "object NoOpBrowserStartupTracer : BrowserStartupTracer",
            "object AndroidBrowserStartupTracer : BrowserStartupTracer",
            "override fun isEnabled(): Boolean = false",
            "override fun isEnabled(): Boolean = Trace.isEnabled()",
            "if (!tracer.isEnabled()) return block()",
            "tracer.beginSection(operation)",
            "tracer.endSection()",
        )
    )
    tab_manager_path = APP_MAIN / "TabManager.kt"
    tab_manager_text = tab_manager_path.read_text(encoding="utf-8", errors="replace") if tab_manager_path.is_file() else ""
    tab_manager_traced = [
        name
        for name in re.findall(r'browserStartupTrace\(\s*tracer\s*,\s*"([^"]*)"', tab_manager_text)
    ]
    expected_tab_manager_markers = (
        "Summit attach restored tabs",
        "Summit switch active tab",
        "Summit capture active tab",
        "Summit capture thumbnail",
        "Summit allocate thumbnail bitmap",
        "Summit thumbnail web.draw",
        "Summit publish thumbnail",
    )
    tab_manager_default_noop = (
        "private val tracer: BrowserStartupTracer = NoOpBrowserStartupTracer" in tab_manager_text
        and "android.os.Trace" not in tab_manager_text
    )
    tab_manager_direct_calls = re.findall(r'browserStartupTrace\(\s*"', tab_manager_text)
    tab_manager_jvm_tracer_ok = (
        tab_manager_default_noop
        and not tab_manager_direct_calls
        and sorted(tab_manager_traced) == sorted(expected_tab_manager_markers)
    )
    session_path = APP_MAIN / "BrowserTabSession.kt"
    session_text = session_path.read_text(encoding="utf-8", errors="replace") if session_path.is_file() else ""
    android_wiring_ok = "val tabs = TabManager(onTabRemoved, AndroidBrowserStartupTracer)" in session_text
    production_constructors_ok = True
    if APP_MAIN.is_dir():
        for path in sorted(APP_MAIN.rglob("*.kt")):
            if path.name == "TabManager.kt":
                continue
            text = path.read_text(encoding="utf-8", errors="replace")
            for match in re.finditer(r"\bTabManager\s*\(", text):
                line_start = text.rfind("\n", 0, match.start()) + 1
                line_end = text.find("\n", match.end())
                line_end = len(text) if line_end < 0 else line_end
                call_line = text[line_start:line_end]
                if path != session_path or "AndroidBrowserStartupTracer" not in call_line:
                    production_constructors_ok = False
    edge_script = REPO_ROOT / "app" / "src" / "main" / "assets" / "edge_script.js"
    switcher = APP_MAIN / "TabSwitcherController.kt"
    packing = APP_MAIN / "TabGridPacking.kt"
    persistence = APP_MAIN / "TabPersistenceController.kt"
    edge_ok = edge_script.is_file() and "refreshNativeInsets" in edge_script.read_text(encoding="utf-8", errors="replace")
    switcher_text = switcher.read_text(encoding="utf-8", errors="replace") if switcher.is_file() else ""
    persistence_text = persistence.read_text(encoding="utf-8", errors="replace") if persistence.is_file() else ""
    r2_reuse_ok = "val reusable = filterChanged" in switcher_text and "TabGridPacking" in switcher_text
    packing_ok = packing.is_file() and "object TabGridPacking" in packing.read_text(encoding="utf-8", errors="replace")

    restore_start = persistence_text.find("fun restore()")
    restore_end = persistence_text.find("fun scheduleSave", restore_start) if restore_start >= 0 else -1
    restore_block = persistence_text[restore_start:restore_end] if restore_start >= 0 and restore_end > restore_start else ""
    disk_marker_pos = restore_block.find('browserStartupTrace("Summit restore session from disk")')
    else_pos = restore_block.find("} else {")
    memory_marker_pos = restore_block.find(f'browserStartupTrace("{MEMORY_MARKERS[0]}")')
    memory_restore_pos = restore_block.find("restoreTabs(inProcess.tabs", memory_marker_pos) if memory_marker_pos >= 0 else -1
    restore_branch_markers_ok = (
        0 <= disk_marker_pos < else_pos < memory_marker_pos < memory_restore_pos
        and "restoreTabs(restoredTabs, restoredGroups)" in restore_block[disk_marker_pos:else_pos]
    )

    show_idx = switcher_text.find("fun show(")
    guard_idx = switcher_text.find("if (isShowing) return", show_idx) if show_idx >= 0 else -1
    open_idx = switcher_text.find('browserStartupTrace("Summit open tab grid")', show_idx) if show_idx >= 0 else -1
    capture_idx = switcher_text.find("captureActiveTab()", show_idx) if show_idx >= 0 else -1
    container_idx = switcher_text.find("val container = TouchWatchFrameLayout", show_idx) if show_idx >= 0 else -1
    open_grid_wraps_capture = 0 <= show_idx <= guard_idx < open_idx < capture_idx < container_idx

    marker_format = re.compile(r"^Summit [A-Za-z0-9_. -]+$")
    unsafe_markers = [name for name in names if "$" in name or not marker_format.match(name)]
    privacy_tokens = ("http://", "https://", "www.", "content://", "file://", "serial", "title")
    privacy_markers_static = (
        not dynamic
        and not unsafe_markers
        and not any(token in name.lower() for name in names for token in privacy_tokens)
    )
    ok = (
        not missing
        and not dynamic
        and not direct_summit
        and helper_ok
        and tracer_helper_ok
        and tab_manager_jvm_tracer_ok
        and android_wiring_ok
        and production_constructors_ok
        and edge_ok
        and r2_reuse_ok
        and packing_ok
        and restore_branch_markers_ok
        and open_grid_wraps_capture
        and privacy_markers_static
    )
    return {
        "static_markers": sorted(set(names)),
        "dynamic_markers": dynamic,
        "unsafe_markers": unsafe_markers,
        "direct_summit_sections": direct_summit,
        "missing_expected_markers": missing,
        "helper_try_finally": helper_ok,
        "tracer_helper_ok": tracer_helper_ok,
        "tab_manager_traced_markers": sorted(tab_manager_traced),
        "tab_manager_jvm_tracer_ok": tab_manager_jvm_tracer_ok,
        "tab_manager_android_wiring_ok": android_wiring_ok,
        "tab_manager_production_constructors_ok": production_constructors_ok,
        "r2_edge_refresh_insets": edge_ok,
        "r2_grid_reuse_path": r2_reuse_ok,
        "r2_grid_packing": packing_ok,
        "restore_branch_markers_ok": restore_branch_markers_ok,
        "open_grid_wraps_capture": open_grid_wraps_capture,
        "open_grid_scope_ok": open_grid_wraps_capture,
        "privacy_markers_static": privacy_markers_static,
        "ok": ok,
    }


def parse_adb_devices(text: str) -> list[dict[str, str]]:
    devices: list[dict[str, str]] = []
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("List of devices") or line.startswith("*"):
            continue
        parts = line.split()
        if len(parts) < 2:
            continue
        devices.append({"serial": parts[0], "state": parts[1], "details": " ".join(parts[2:])})
    return devices


def select_device(devices: list[dict[str, str]], serial: str | None) -> dict[str, str]:
    if serial:
        matches = [d for d in devices if d["serial"] == serial]
        if not matches:
            raise SelectionError("DEVICE_NOT_FOUND", "Không thấy đúng serial được yêu cầu trong adb devices -l")
        if matches[0]["state"] != "device":
            raise SelectionError("DEVICE_UNAVAILABLE", f"Thiết bị được chọn không ở trạng thái device ({matches[0]['state']})")
        return matches[0]
    if not devices:
        raise SelectionError("NO_DEVICE", "Không có thiết bị Android kết nối (adb devices -l rỗng)")
    if len(devices) > 1:
        raise SelectionError(
            "MULTIPLE_DEVICES_REQUIRE_SERIAL",
            "Có nhiều thiết bị; bắt buộc truyền --serial rõ ràng, không tự chọn thiết bị",
        )
    if devices[0]["state"] != "device":
        raise SelectionError("DEVICE_UNAVAILABLE", f"Thiết bị duy nhất không sẵn sàng ({devices[0]['state']})")
    return devices[0]


def device_fingerprint(serial: str) -> str:
    return hashlib.sha256(serial.encode("utf-8")).hexdigest()[:12]


def _adb_shell(adb: str, serial: str, *args: str, timeout: int = 15) -> subprocess.CompletedProcess[str]:
    return _run([adb, "-s", serial, "shell", *args], timeout=timeout)


def build_preflight(serial: str | None = None, require: set[str] | None = None) -> dict[str, Any]:
    required = set(require or ())
    issues: list[dict[str, str]] = []
    adb_path = shutil.which("adb")
    trace_processor = resolve_trace_processor()
    tools = {
        "adb": bool(adb_path),
        "trace_processor": bool(trace_processor),
        "java": bool(shutil.which("java")),
        "gradle_wrapper": (REPO_ROOT / "gradlew").is_file(),
        "node": bool(shutil.which("node")),
        "android_sdk_env": bool(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")),
        "perfetto_config": PERFETTO_CONFIG.is_file(),
        "frame_summary_sql": FRAME_SUMMARY_SQL.is_file(),
        "sections_sql": SECTIONS_SQL.is_file(),
    }
    source = scan_source_markers()
    if not source["ok"]:
        issues.append({"code": "SOURCE_CHECK_FAILED", "message": "Marker tĩnh hoặc mốc R2 chưa đạt kiểm tra nguồn"})

    devices: list[dict[str, str]] = []
    selected: dict[str, str] | None = None
    if not adb_path:
        issues.append({"code": "ADB_MISSING", "message": "Thiếu adb trong PATH"})
    else:
        try:
            result = _run([adb_path, "devices", "-l"], timeout=10)
            if result.returncode != 0:
                issues.append({"code": "ADB_FAILED", "message": "adb devices -l thất bại"})
            else:
                devices = parse_adb_devices(result.stdout)
        except (OSError, subprocess.SubprocessError):
            issues.append({"code": "ADB_FAILED", "message": "Không chạy được adb devices -l"})
        try:
            selected = select_device(devices, serial)
        except SelectionError as error:
            issues.append({"code": error.code, "message": str(error)})

    selected_report: dict[str, Any] | None = None
    app_installed: bool | None = None
    if selected and adb_path:
        # Chỉ ghi trạng thái an toàn; không đưa serial, model, SDK, WebView hay
        # bất kỳ danh tính thiết bị nào vào báo cáo.
        selected_report = {"state": selected["state"]}
        try:
            proc = _adb_shell(adb_path, selected["serial"], "pm", "path", "com.example.webedge")
            app_installed = proc.returncode == 0 and any(
                line.strip().startswith("package:") for line in proc.stdout.splitlines()
            )
            selected_report["app_installed"] = app_installed
            if not app_installed:
                issues.append({"code": "APP_NOT_INSTALLED", "message": "Không thấy gói com.example.webedge trên thiết bị thử"})
        except (OSError, subprocess.SubprocessError):
            selected_report["app_installed"] = None
            issues.append({"code": "APP_CHECK_FAILED", "message": "Không kiểm tra được gói ứng dụng trên thiết bị thử"})
        if "capture" in required:
            try:
                proc = _adb_shell(adb_path, selected["serial"], "command", "-v", "perfetto")
                if proc.returncode != 0 or not proc.stdout.strip():
                    issues.append({"code": "PERFETTO_MISSING", "message": "Thiết bị không có lệnh perfetto"})
            except (OSError, subprocess.SubprocessError):
                issues.append({"code": "PERFETTO_CHECK_FAILED", "message": "Không kiểm tra được perfetto trên thiết bị"})

    tool_requirements = {
        "parse": [("trace_processor", "TRACE_PROCESSOR_MISSING", "Thiếu trace_processor_shell")],
        "source": [("source_ok", "SOURCE_CHECK_FAILED", "Kiểm tra marker nguồn thất bại")],
        "build": [
            ("java", "JAVA_MISSING", "Thiếu java/JDK"),
            ("gradle_wrapper", "GRADLEW_MISSING", "Thiếu gradlew"),
            ("android_sdk_env", "ANDROID_SDK_ENV_MISSING", "Thiếu ANDROID_HOME/ANDROID_SDK_ROOT"),
        ],
    }
    required_failures: list[str] = []
    for req in sorted(required):
        if req == "device":
            if not adb_path or selected is None:
                required_failures.append("device")
        elif req == "capture":
            needed = bool(
                adb_path
                and selected is not None
                and source["ok"]
                and app_installed is True
                and tools.get("trace_processor")
                and tools.get("perfetto_config")
            )
            if not needed:
                required_failures.append("capture")
            # Device perfetto and source checks are appended to issues above.
        elif req in tool_requirements:
            for key, code, message in tool_requirements[req]:
                ok = source["ok"] if key == "source_ok" else bool(tools.get(key))
                if not ok:
                    required_failures.append(f"{req}:{key}")
                    if not any(issue["code"] == code for issue in issues):
                        issues.append({"code": code, "message": message})
        else:
            raise UsageError(f"Yêu cầu preflight không hợp lệ: {req}")

    if "capture" in required:
        if not tools.get("trace_processor"):
            required_failures.append("capture:trace_processor")
            if not any(issue["code"] == "TRACE_PROCESSOR_MISSING" for issue in issues):
                issues.append({"code": "TRACE_PROCESSOR_MISSING", "message": "Thiếu trace_processor_shell để kiểm tra marker sau khi thu trace"})
        if any(issue["code"] == "PERFETTO_MISSING" for issue in issues):
            required_failures.append("capture:perfetto")

    ok = not required_failures
    status = "OK" if ok and not issues else ("DEGRADED" if ok else "BLOCKED")
    return {
        "schema": "summit-r3-preflight-v1",
        "generated_at_utc": utc_now(),
        "status": status,
        "ok": ok,
        "required": sorted(required),
        "required_failures": sorted(set(required_failures)),
        "issues": issues,
        "tools": tools,
        "devices": {
            "count": len(devices),
            "selected": selected_report,
        },
        "source": source,
        "policy": "Không cài APK, không xóa dữ liệu, không force-stop, không đổi cấu hình thiết bị.",
    }


def _ms(ns: float) -> float:
    return round(ns / 1_000_000.0, 3)


def nearest_rank(values: list[float], percentile: int) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    rank = int(math.ceil((len(ordered) * percentile) / 100.0))
    rank = max(1, min(len(ordered), rank))
    return ordered[rank - 1]


def _num(value: Any, label: str) -> float:
    try:
        result = float(value)
    except (TypeError, ValueError) as error:
        raise AnalyzeError("INVALID_INPUT", f"Giá trị số không hợp lệ ở {label}") from error
    if math.isnan(result) or math.isinf(result):
        raise AnalyzeError("INVALID_INPUT", f"Giá trị số không hữu hạn ở {label}")
    return result


def normalize_sections(raw: Any) -> list[dict[str, Any]]:
    if not isinstance(raw, list):
        raise AnalyzeError("INVALID_INPUT", "sections phải là danh sách")
    normalized: list[dict[str, Any]] = []
    for index, item in enumerate(raw):
        if not isinstance(item, dict):
            raise AnalyzeError("INVALID_INPUT", "Mỗi section phải là object")
        name = item.get("name")
        if not isinstance(name, str) or not name.strip():
            raise AnalyzeError("INVALID_INPUT", "Section thiếu name")
        start = _num(item.get("ts_ns", item.get("ts", 0)), "ts_ns")
        dur = _num(item.get("dur_ns", item.get("dur", 0)), "dur_ns")
        if start < 0 or dur < 0:
            raise AnalyzeError("INVALID_INPUT", "ts/dur của section phải không âm")
        thread = item.get("thread", item.get("thread_name", item.get("track_id", "main")))
        thread_key = str(thread) if thread not in (None, "") else "main"
        parent_id = item.get("parent_id")
        if parent_id in (0, "0", "", None):
            parent_id = None
        sid = item.get("id", index + 1)
        normalized.append(
            {
                "id": str(sid),
                "order": index,
                "name": name,
                "start": start,
                "end": start + dur,
                "dur": dur,
                "thread": thread_key,
                "parent_id": str(parent_id) if parent_id is not None else None,
            }
        )
    return normalized


def build_section_stats(raw_sections: Any) -> dict[str, Any]:
    sections = normalize_sections(raw_sections)
    if not sections:
        raise AnalyzeError("EMPTY_TRACE", "Không có section Summit nào trong dữ liệu", EXIT_EMPTY)

    by_thread: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for section in sections:
        by_thread[section["thread"]].append(section)

    parents: dict[int, dict[str, Any] | None] = {}
    children: dict[int, list[dict[str, Any]]] = defaultdict(list)
    by_id: dict[tuple[str, str], dict[str, Any]] = {}
    for thread, group in by_thread.items():
        for section in group:
            by_id[(thread, section["id"])] = section

    def encloses(outer: dict[str, Any], inner: dict[str, Any]) -> bool:
        return outer["start"] <= inner["start"] and outer["end"] >= inner["end"]

    for thread, group in by_thread.items():
        for section in group:
            parent: dict[str, Any] | None = None
            explicit_id = section["parent_id"]
            if explicit_id is not None:
                candidate = by_id.get((thread, explicit_id))
                if (
                    candidate is not None
                    and candidate is not section
                    and candidate["order"] < section["order"]
                    and encloses(candidate, section)
                ):
                    parent = candidate
            if parent is None:
                candidates = [
                    other
                    for other in group
                    if other is not section and encloses(other, section)
                ]
                if candidates:
                    strict = [other for other in candidates if (other["end"] - other["start"]) > (section["end"] - section["start"])]
                    if strict:
                        parent = min(strict, key=lambda o: ((o["end"] - o["start"]), o["order"]))
                    else:
                        earlier = [other for other in candidates if other["order"] < section["order"]]
                        if earlier:
                            parent = max(earlier, key=lambda o: o["order"])
            parents[section["order"]] = parent
            if parent is not None:
                children[parent["order"]].append(section)

    sibling_overlaps = 0
    exclusive_by_order: dict[int, float] = {}
    for parent in sections:
        direct = sorted(children.get(parent["order"], []), key=lambda s: (s["start"], s["end"]))
        intervals: list[tuple[float, float]] = []
        for child in direct:
            clipped_start = max(parent["start"], child["start"])
            clipped_end = min(parent["end"], child["end"])
            if clipped_end > clipped_start:
                if intervals and clipped_start < intervals[-1][1]:
                    sibling_overlaps += 1
                intervals.append((clipped_start, clipped_end))
        merged: list[list[float]] = []
        for start, end in sorted(intervals):
            if merged and start <= merged[-1][1]:
                merged[-1][1] = max(merged[-1][1], end)
            else:
                merged.append([start, end])
        covered = sum(end - start for start, end in merged)
        exclusive_by_order[parent["order"]] = max(0.0, parent["dur"] - covered)

    depths: dict[int, int] = {}

    def depth_of(section: dict[str, Any], visiting: set[int] | None = None) -> int:
        order = section["order"]
        if order in depths:
            return depths[order]
        active = visiting or set()
        if order in active:
            raise AnalyzeError("INVALID_INPUT", "Quan hệ section cha/con bị vòng lặp")
        active.add(order)
        parent = parents[order]
        depths[order] = 1 if parent is None else depth_of(parent, active) + 1
        active.remove(order)
        return depths[order]

    max_depth = max(depth_of(section) for section in sections)
    grouped: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for section in sections:
        grouped[section["name"]].append(section)

    by_marker: dict[str, dict[str, Any]] = {}
    for name in sorted(grouped):
        items = grouped[name]
        inclusive = sorted(item["dur"] for item in items)
        exclusive = sum(exclusive_by_order[item["order"]] for item in items)
        by_marker[name] = {
            "count": len(items),
            "total_inclusive_ms": _ms(sum(inclusive)),
            "total_exclusive_ms": _ms(exclusive),
            "p50_inclusive_ms": _ms(nearest_rank(inclusive, 50) or 0.0),
            "p95_inclusive_ms": _ms(nearest_rank(inclusive, 95) or 0.0),
            "max_inclusive_ms": _ms(max(inclusive)),
            "threads": sorted({item["thread"] for item in items}),
        }

    total_inclusive_ns = sum(item["dur"] for item in sections)
    total_exclusive_ns = sum(exclusive_by_order[item["order"]] for item in sections)
    return {
        "total_sections": len(sections),
        "thread_count": len(by_thread),
        "max_depth": max_depth,
        "sibling_overlap_count": sibling_overlaps,
        "total_inclusive_ms": _ms(total_inclusive_ns),
        "total_exclusive_ms": _ms(total_exclusive_ns),
        "coverage_note": EXCLUSIVE_SCOPE_NOTE,
        "by_marker": by_marker,
    }


def _parse_nonnegative_int_csv(value: str, label: str, row_number: int) -> int:
    if not re.fullmatch(r"[0-9]+", value):
        raise AnalyzeError(
            "TRACE_PARSE_ERROR",
            f"Hàng {row_number}: {label} phải là số nguyên không âm, nhận {value!r}",
        )
    return int(value)


def parse_sections_csv(text: str) -> list[dict[str, Any]]:
    stripped = text.lstrip("\ufeff").strip()
    if not stripped:
        return []
    reader = csv.DictReader(io.StringIO(stripped))
    if reader.fieldnames is None:
        raise AnalyzeError("TRACE_PARSE_ERROR", "Không đọc được CSV section từ trace_processor")
    reader.fieldnames = [name.strip() for name in reader.fieldnames]
    missing_columns = [column for column in SECTIONS_REQUIRED_COLUMNS if column not in reader.fieldnames]
    if missing_columns:
        raise AnalyzeError(
            "TRACE_PARSE_ERROR",
            "CSV section thiếu cột bắt buộc: " + ", ".join(missing_columns),
        )
    has_upid = "upid" in reader.fieldnames
    has_process = "process_name" in reader.fieldnames
    if has_upid != has_process:
        raise AnalyzeError(
            "TRACE_PARSE_ERROR",
            "CSV section phải có đủ cặp cột upid và process_name (hoặc bỏ cả hai)",
        )

    def required_cell(row: dict[str, Any], column: str, row_number: int) -> str:
        value = row.get(column)
        if value is None:
            raise AnalyzeError(
                "TRACE_PARSE_ERROR",
                f"Hàng {row_number}: thiếu giá trị cột {column} (phân biệt 0 thực với ô trống)",
            )
        value = value.strip()
        if value == "":
            raise AnalyzeError(
                "TRACE_PARSE_ERROR",
                f"Hàng {row_number}: cột {column} bị trống (phân biệt 0 thực với thiếu dữ liệu)",
            )
        return value

    result: list[dict[str, Any]] = []
    seen_ids: set[int] = set()
    seen_upids: set[int] = set()
    for row_number, row in enumerate(reader, start=2):
        if None in row and row[None]:
            raise AnalyzeError("TRACE_PARSE_ERROR", f"Hàng {row_number}: số cột nhiều hơn header")
        id_value = _parse_nonnegative_int_csv(required_cell(row, "id", row_number), "id", row_number)
        if id_value in seen_ids:
            raise AnalyzeError("TRACE_PARSE_ERROR", f"Hàng {row_number}: id {id_value} bị trùng")
        seen_ids.add(id_value)
        ts_value = _parse_nonnegative_int_csv(required_cell(row, "ts", row_number), "ts", row_number)
        dur_value = _parse_nonnegative_int_csv(required_cell(row, "dur", row_number), "dur", row_number)
        name = required_cell(row, "name", row_number)
        parent_value = _parse_nonnegative_int_csv(
            required_cell(row, "parent_id", row_number), "parent_id", row_number
        )
        track_value = _parse_nonnegative_int_csv(
            required_cell(row, "track_id", row_number), "track_id", row_number
        )
        thread_name = required_cell(row, "thread_name", row_number)
        if has_upid:
            upid_value = _parse_nonnegative_int_csv(required_cell(row, "upid", row_number), "upid", row_number)
            process_name = required_cell(row, "process_name", row_number)
            if process_name != TARGET_PROCESS:
                raise AnalyzeError(
                    "TRACE_PARSE_ERROR",
                    f"Hàng {row_number}: process_name {process_name!r} khác {TARGET_PROCESS!r}; "
                    "chỉ phân tích đúng tiến trình mục tiêu",
                )
            seen_upids.add(upid_value)
        result.append(
            {
                "id": str(id_value),
                "name": name,
                "ts_ns": float(ts_value),
                "dur_ns": float(dur_value),
                "parent_id": str(parent_value) if parent_value != 0 else None,
                "thread": f"{thread_name}:{track_value}",
            }
        )
    if has_upid and len(seen_upids) > 1:
        raise AnalyzeError(
            "AMBIGUOUS_PROCESS",
            f"CSV section chứa {len(seen_upids)} upid của {TARGET_PROCESS}; "
            "không gộp nhiều vòng đời tiến trình trong một lượt",
            EXIT_AMBIGUOUS,
        )
    return result
def _p99_meta(sample_count: int, p99_value: float | None) -> dict[str, Any]:
    reliable = sample_count >= P99_MIN_SAMPLES and p99_value is not None
    if reliable:
        note = f"Đủ {sample_count} mẫu (ngưỡng {P99_MIN_SAMPLES}); báo cáo p99 theo ngưỡng công cụ."
    elif sample_count < P99_MIN_SAMPLES:
        note = (
            f"Không đủ {P99_MIN_SAMPLES} mẫu (chỉ có {sample_count}); "
            "không báo cáo p99 như số liệu đáng tin."
        )
    else:
        note = "Đủ mẫu nhưng thiếu giá trị p99; không báo cáo p99 đáng tin."
    return {
        "p99_reliable": reliable,
        "p99_min_samples": P99_MIN_SAMPLES,
        "p99_note": note,
    }


def summarize_frames(raw_frames: Any) -> dict[str, Any]:
    if raw_frames is None:
        return {
            "sample_count": 0,
            "surface_frames": 0,
            "classified_frames": None,
            "janky_frames": None,
            "deadline_missed_frames": None,
            "jank_percent": None,
            "p50_ms": None,
            "p90_ms": None,
            "p95_ms": None,
            "p99_ms": None,
            "longest_ms": None,
            "scope_note": FRAMES_SCOPE_NOTE,
            "note": "Không có dữ liệu FrameTimeline; N/A.",
            **_p99_meta(0, None),
        }
    if not isinstance(raw_frames, list):
        raise AnalyzeError("INVALID_INPUT", "frames phải là danh sách")
    groups: dict[Any, dict[str, Any]] = {}
    for index, frame in enumerate(raw_frames):
        if not isinstance(frame, dict):
            raise AnalyzeError("INVALID_INPUT", "Mỗi frame phải là object")
        if "dur_ns" in frame:
            dur_ns = _num(frame.get("dur_ns"), "dur_ns")
        elif "duration_ns" in frame:
            dur_ns = _num(frame.get("duration_ns"), "duration_ns")
        elif "duration_ms" in frame:
            dur_ns = _num(frame.get("duration_ms"), "duration_ms") * 1_000_000.0
        else:
            dur_ns = _num(frame.get("dur", 0), "dur")
        if dur_ns <= 0:
            continue
        token = frame.get("surface_frame_token")
        upid = frame.get("upid", 0)
        key: Any = (upid, token) if token is not None else ("__synthetic__", index)
        jank_type = frame.get("jank_type")
        normalized = "" if jank_type is None else str(jank_type)
        classified = jank_type is not None and normalized not in ("", "Unknown")
        janky = classified and normalized != "None"
        deadline = "deadline missed" in normalized.lower()
        entry = groups.setdefault(
            key,
            {"dur": 0.0, "classified": 0, "janky": 0, "deadline": 0},
        )
        entry["dur"] = max(entry["dur"], dur_ns)
        entry["classified"] = max(entry["classified"], int(classified))
        entry["janky"] = max(entry["janky"], int(janky))
        entry["deadline"] = max(entry["deadline"], int(deadline))

    if not groups:
        return {
            "sample_count": 0,
            "surface_frames": 0,
            "classified_frames": 0,
            "janky_frames": 0,
            "deadline_missed_frames": 0,
            "jank_percent": None,
            "p50_ms": None,
            "p90_ms": None,
            "p95_ms": None,
            "p99_ms": None,
            "longest_ms": None,
            "scope_note": FRAMES_SCOPE_NOTE,
            "note": "Mẫu frame rỗng; các percentile để N/A.",
            **_p99_meta(0, None),
        }
    durations = [entry["dur"] for entry in groups.values()]
    classified_count = sum(entry["classified"] for entry in groups.values())
    janky_count = sum(entry["janky"] for entry in groups.values())
    deadline_count = sum(entry["deadline"] for entry in groups.values())
    jank_percent = round(100.0 * janky_count / classified_count, 2) if classified_count else None
    sample_count = len(groups)
    p99_value = _ms(nearest_rank(durations, 99) or 0.0) if sample_count >= P99_MIN_SAMPLES else None
    return {
        "sample_count": sample_count,
        "surface_frames": sample_count,
        "classified_frames": classified_count,
        "janky_frames": janky_count,
        "deadline_missed_frames": deadline_count,
        "jank_percent": jank_percent,
        "p50_ms": _ms(nearest_rank(durations, 50) or 0.0),
        "p90_ms": _ms(nearest_rank(durations, 90) or 0.0),
        "p95_ms": _ms(nearest_rank(durations, 95) or 0.0),
        "p99_ms": p99_value,
        "longest_ms": _ms(max(durations)),
        "scope_note": FRAMES_SCOPE_NOTE,
        "note": None,
        **_p99_meta(sample_count, p99_value),
    }


def parse_frame_summary_csv(text: str) -> dict[str, Any]:
    stripped = text.lstrip("\ufeff").strip()
    if not stripped:
        raise AnalyzeError("TRACE_PARSE_ERROR", "frame-summary.sql không trả về hàng nào")
    reader = csv.DictReader(io.StringIO(stripped))
    if reader.fieldnames is None or "surface_frames" not in reader.fieldnames:
        raise AnalyzeError("TRACE_PARSE_ERROR", "Thiếu cột surface_frames trong frame-summary.sql")
    rows = list(reader)
    if not rows:
        raise AnalyzeError("TRACE_PARSE_ERROR", "frame-summary.sql không có dữ liệu")
    row = rows[0]

    def maybe_int(key: str) -> int | None:
        value = (row.get(key) or "").strip()
        if value in ("", "N/A", "NULL", "None"):
            return None
        try:
            number = float(value)
        except ValueError as error:
            raise AnalyzeError("TRACE_PARSE_ERROR", f"Giá trị số không hợp lệ ở {key}") from error
        if not math.isfinite(number) or not number.is_integer():
            raise AnalyzeError("TRACE_PARSE_ERROR", f"Giá trị số nguyên không hợp lệ ở {key}")
        return int(number)

    def maybe_float(key: str) -> float | None:
        value = (row.get(key) or "").strip()
        if value in ("", "N/A", "NULL", "None"):
            return None
        try:
            number = float(value)
        except ValueError as error:
            raise AnalyzeError("TRACE_PARSE_ERROR", f"Giá trị số không hợp lệ ở {key}") from error
        if not math.isfinite(number):
            raise AnalyzeError("TRACE_PARSE_ERROR", f"Giá trị số không hữu hạn ở {key}")
        return round(number, 3)

    surface = maybe_int("surface_frames")
    sample_count = surface if surface is not None else 0
    raw_p99 = maybe_float("p99_ms") if sample_count >= P99_MIN_SAMPLES else None
    p99_value = raw_p99 if sample_count >= P99_MIN_SAMPLES else None
    result = {
        "sample_count": sample_count,
        "surface_frames": surface,
        "classified_frames": maybe_int("classified_frames"),
        "janky_frames": maybe_int("janky_frames"),
        "deadline_missed_frames": maybe_int("deadline_missed_frames"),
        "jank_percent": maybe_float("jank_percent"),
        "p50_ms": maybe_float("p50_ms"),
        "p90_ms": maybe_float("p90_ms"),
        "p95_ms": maybe_float("p95_ms"),
        "p99_ms": p99_value,
        "longest_ms": maybe_float("longest_ms"),
        "scope_note": FRAMES_SCOPE_NOTE,
        "note": "FrameTimeline không có mẫu; N/A." if surface in (None, 0) else None,
        **_p99_meta(sample_count, p99_value),
    }
    if surface in (None, 0):
        result["jank_percent"] = None
        for key in ("p50_ms", "p90_ms", "p95_ms", "p99_ms", "longest_ms"):
            result[key] = None
        result.update(_p99_meta(0, None))
    return result
def _parse_meminfo_number(token: str, label: str) -> int:
    value = token.strip()
    if not re.fullmatch(r"[0-9]+|[0-9]{1,3}(?:[.,][0-9]{3})+", value):
        raise AnalyzeError("MEMINFO_PARSE_ERROR", f"Số meminfo không hợp lệ ở {label}: {token!r}")
    return int(value.replace(",", "").replace(".", ""))


def parse_meminfo_text(text: str) -> tuple[list[int], dict[str, int]]:
    headers = list(re.finditer(r"\*\*\s*MEMINFO in pid\s+[0-9]+\s+\[([^\]]+)\]\s*\*\*", text))
    if len(headers) > 1:
        raise AnalyzeError(
            "MEMINFO_MULTIPLE_SAMPLES",
            "Một tệp meminfo chứa nhiều khối/mẫu; mỗi tệp chỉ được chứa một mẫu (dùng nhiều --meminfo)",
        )
    for header in headers:
        process_name = header.group(1).strip()
        if process_name != TARGET_PROCESS:
            raise AnalyzeError(
                "MEMINFO_PROCESS_MISMATCH",
                f"Meminfo thuộc tiến trình {process_name!r}, không phải {TARGET_PROCESS!r}",
            )

    pss_matches = list(re.finditer(r"TOTAL\s+PSS\s*:\s*([0-9][0-9.,]*)", text, re.IGNORECASE))
    if len(pss_matches) > 1:
        raise AnalyzeError(
            "MEMINFO_MULTIPLE_SAMPLES",
            "Một tệp meminfo chứa nhiều dòng TOTAL PSS; mỗi tệp chỉ được chứa một mẫu",
        )
    values: list[int] = []
    if pss_matches:
        values = [_parse_meminfo_number(pss_matches[0].group(1), "TOTAL PSS")]
    else:
        for line in text.splitlines():
            if re.search(r"TOTAL\s+PSS\s*:", line, re.IGNORECASE):
                raise AnalyzeError("MEMINFO_PARSE_ERROR", "Dòng TOTAL PSS thiếu số hợp lệ")
            match = re.match(r"^\s*TOTAL\s+([^\s]+)\b", line)
            if match:
                values.append(_parse_meminfo_number(match.group(1), "TOTAL"))
        if len(values) > 1:
            raise AnalyzeError(
                "MEMINFO_MULTIPLE_SAMPLES",
                "Một tệp meminfo chứa nhiều dòng TOTAL; mỗi tệp chỉ được chứa một mẫu",
            )

    heaps: dict[str, int] = {}
    heap_names = r"(Native Heap|Dalvik Heap|Java Heap|Graphics|GL|Unknown|Code|Stack)"
    heap_pattern = re.compile(r"^\s*" + heap_names + r"\s+([0-9][0-9.,]*)\b")
    heap_any = re.compile(r"^\s*" + heap_names + r"\s+(\S+)")
    for line in text.splitlines():
        match = heap_pattern.match(line)
        if match:
            name = match.group(1)
            if name not in heaps:
                heaps[name] = _parse_meminfo_number(match.group(2), name)
            continue
        malformed = heap_any.match(line)
        if malformed:
            raise AnalyzeError(
                "MEMINFO_PARSE_ERROR",
                f"Dòng heap {malformed.group(1)} không có số hợp lệ: {malformed.group(2)!r}",
            )
    return values, heaps
def normalize_pss_samples(raw: Any) -> list[dict[str, Any]]:
    if raw is None:
        return []
    if not isinstance(raw, list):
        raise AnalyzeError("INVALID_INPUT", "pss phải là danh sách")
    samples: list[dict[str, Any]] = []
    for index, item in enumerate(raw):
        if isinstance(item, (int, float)):
            pss_kb = _num(item, "pss_kb")
            label: Any = index + 1
            heaps: dict[str, Any] = {}
        elif isinstance(item, dict):
            pss_kb = _num(item.get("pss_kb", item.get("value_kb")), "pss_kb")
            label = item.get("round", item.get("label", index + 1))
            raw_heaps = item.get("heaps_kb", {})
            heaps = raw_heaps if isinstance(raw_heaps, dict) else {}
        else:
            raise AnalyzeError("INVALID_INPUT", "Mẫu pss không hợp lệ")
        samples.append({"label": label, "pss_kb": round(pss_kb, 3), "heaps_kb": heaps})
    return samples


def summarize_pss(samples: list[dict[str, Any]]) -> dict[str, Any] | None:
    if not samples:
        return None
    values = [float(sample["pss_kb"]) for sample in samples]
    labels = [sample["label"] for sample in samples]
    heap_latest = {str(key): value for key, value in samples[-1].get("heaps_kb", {}).items()}
    return {
        "sample_count": len(samples),
        "p50_kb": round(nearest_rank(values, 50) or 0.0, 3),
        "min_kb": round(min(values), 3),
        "max_kb": round(max(values), 3),
        "first_kb": round(values[0], 3),
        "last_kb": round(values[-1], 3),
        "delta_first_to_last_kb": round(values[-1] - values[0], 3),
        "labels": [str(label) for label in labels],
        "heap_latest_kb": heap_latest,
        "values_kb": [round(value, 3) for value in values],
    }


def _run_trace_processor(trace_processor: str, sql_path: Path, trace_path: Path, timeout: int = 120) -> str:
    if not sql_path.is_file():
        raise AnalyzeError("SQL_MISSING", f"Thiếu tệp SQL {sql_path.name}")
    try:
        proc = _run([trace_processor, "-q", str(sql_path), str(trace_path)], timeout=timeout)
    except (OSError, subprocess.SubprocessError) as error:
        raise AnalyzeError("TRACE_PROCESSOR_FAILED", "Không chạy được trace_processor") from error
    if proc.returncode != 0:
        raise AnalyzeError("TRACE_PROCESSOR_FAILED", f"trace_processor thoát mã {proc.returncode}")
    return proc.stdout


def analyze_trace_path(
    trace_path: Path,
    scenario: str,
    extra_required: list[str] | None = None,
    meminfo_paths: list[Path] | None = None,
) -> tuple[dict[str, Any], int]:
    required = _required_for(scenario, extra_required)
    forbidden = _forbidden_for(scenario, required)
    trace_path = Path(trace_path)
    if not trace_path.is_file() or trace_path.stat().st_size == 0:
        result = _error_result(
            "EMPTY_TRACE",
            "Tệp trace thiếu hoặc rỗng (0 byte)",
            synthetic=False,
            data_source="device_trace",
            scenario=scenario,
            required_markers=required,
            forbidden_markers=forbidden,
        )
        return result, EXIT_EMPTY
    trace_processor = resolve_trace_processor()
    if not trace_processor:
        result = _error_result(
            "TRACE_PROCESSOR_MISSING",
            "Thiếu trace_processor_shell; đặt TRACE_PROCESSOR hoặc thêm vào PATH",
            synthetic=False,
            data_source="device_trace",
            scenario=scenario,
            required_markers=required,
            forbidden_markers=forbidden,
        )
        return result, EXIT_TOOL_OR_DATA_ERROR
    warnings: list[str] = []
    try:
        sections_text = _run_trace_processor(trace_processor, SECTIONS_SQL, trace_path)
        raw_sections = parse_sections_csv(sections_text)
        sections = build_section_stats(raw_sections)
        missing, unexpected, operation_scope, operation_sections, validation_issues = _evaluate_scenario_scope(
            raw_sections, sections, scenario, required, forbidden
        )
    except AnalyzeError as error:
        result = _error_result(
            error.code,
            error.message,
            synthetic=False,
            data_source="device_trace",
            scenario=scenario,
            required_markers=required,
            forbidden_markers=forbidden,
        )
        result["warnings"] = warnings
        return result, error.exit_code

    frames: dict[str, Any] | None = None
    try:
        frames_text = _run_trace_processor(trace_processor, FRAME_SUMMARY_SQL, trace_path)
        frames = parse_frame_summary_csv(frames_text)
    except AnalyzeError as error:
        warnings.append(f"FrameTimeline N/A: {error.message}")
        frames = summarize_frames(None)

    pss_samples: list[dict[str, Any]] = []
    for index, meminfo_path in enumerate(meminfo_paths or []):
        if not Path(meminfo_path).is_file():
            warnings.append(f"Bỏ qua meminfo không tồn tại #{index + 1}")
            continue
        try:
            text = Path(meminfo_path).read_text(encoding="utf-8", errors="replace")
            values, heaps = parse_meminfo_text(text)
        except OSError as error:
            warnings.append(f"Không đọc được meminfo #{index + 1}: {error.__class__.__name__}")
            continue
        except AnalyzeError as error:
            result = _error_result(
                error.code,
                error.message,
                synthetic=False,
                data_source="device_trace",
                scenario=scenario,
                required_markers=required,
                forbidden_markers=forbidden,
            )
            result["warnings"] = warnings
            return result, error.exit_code
        if not values:
            warnings.append(f"meminfo #{index + 1} không có dòng TOTAL PSS/TOTAL; bỏ qua")
            continue
        if len(values) > 1:
            result = _error_result(
                "MEMINFO_MULTIPLE_SAMPLES",
                "Một tệp meminfo chứa nhiều mẫu TOTAL; mỗi tệp chỉ được chứa một mẫu",
                synthetic=False,
                data_source="device_trace",
                scenario=scenario,
                required_markers=required,
                forbidden_markers=forbidden,
            )
            result["warnings"] = warnings
            return result, EXIT_TOOL_OR_DATA_ERROR
        if not heaps:
            warnings.append(
                f"meminfo #{index + 1} thiếu các dòng heap đã biết; để trống heaps_kb, "
                "không mượn heap của tiến trình khác"
            )
        pss_samples.append(
            {"label": len(pss_samples) + 1, "pss_kb": values[0], "heaps_kb": heaps}
        )
    if not pss_samples and not meminfo_paths:
        warnings.append("Không có --meminfo: PSS để N/A, không suy đoán từ trace.")
    pss = summarize_pss(pss_samples)

    if missing:
        status = "INCOMPLETE_MISSING_MARKERS"
        exit_code = EXIT_MISSING_MARKERS
    elif unexpected:
        status = "UNEXPECTED_MARKERS"
        exit_code = EXIT_UNEXPECTED_MARKERS
    else:
        status = "OK"
        exit_code = EXIT_OK
    result = {
        "schema": "summit-r3-summary-v1",
        "status": status,
        "synthetic": False,
        "evidence_scope": "ANDROID_TRACE",
        "data_source": "device_trace",
        "scenario": scenario,
        "generated_at_utc": utc_now(),
        "required_markers": list(required),
        "forbidden_markers": list(forbidden),
        "missing_markers": missing,
        "unexpected_markers": unexpected,
        "validation_issues": validation_issues,
        "sections": sections,
        "operation_sections": operation_sections,
        "operation_scope": operation_scope,
        "frames": frames,
        "pss": pss,
        "pss_samples": pss_samples,
        "measurement_scope": _measurement_scope(),
        "marker_semantics": _marker_semantics(),
        "warnings": warnings,
        "notes": [
            "Chỉ số Android chỉ có giá trị khi trace lấy từ thiết bị thử đúng quy trình; không thay bằng số liệu Chromium/Robolectric.",
            *_notes_for(sections, synthetic=False, operation_scope=operation_scope),
        ],
    }
    return result, exit_code


def _required_for(scenario: str, extra_required: list[str] | None = None) -> tuple[str, ...]:
    if scenario not in SCENARIOS:
        raise UsageError(f"Kịch bản không hợp lệ: {scenario}")
    required: list[str] = list(SCENARIOS[scenario]["required"])
    for marker in extra_required or []:
        if marker and marker not in required:
            required.append(marker)
    return tuple(required)


def _forbidden_for(scenario: str, required: tuple[str, ...]) -> tuple[str, ...]:
    if scenario not in SCENARIOS:
        raise UsageError(f"Kịch bản không hợp lệ: {scenario}")
    return tuple(marker for marker in SCENARIOS[scenario].get("forbidden", ()) if marker not in required)


def _evaluate_scenario_markers_legacy(
    normalized: list[dict[str, Any]],
    sections: dict[str, Any],
    scenario: str,
    required: tuple[str, ...],
    forbidden: tuple[str, ...],
) -> tuple[list[str], list[str]]:
    scope = SCENARIOS[scenario]
    root_name = scope.get("scenario_root")
    scoped_names: set[str] = set()
    if root_name:
        roots = [item for item in normalized if item["name"] == root_name]
        if len(roots) > 1:
            raise AnalyzeError(
                "AMBIGUOUS_SESSIONS",
                f"Có {len(roots)} phiên {root_name!r} trong cùng trace; "
                "phải tách từng lượt thao tác thay vì ghép marker giữa các phiên",
                EXIT_AMBIGUOUS,
            )
        if roots:
            root = roots[0]
            scoped_names = {
                item["name"]
                for item in normalized
                if item["thread"] == root["thread"]
                and item["start"] >= root["start"]
                and item["end"] <= root["end"]
            }
    present = set(sections["by_marker"].keys())
    scoped_required = set(scope.get("scoped_required", ()))
    scoped_forbidden = set(scope.get("scoped_forbidden", ()))
    missing = [
        marker
        for marker in required
        if (marker not in scoped_names if marker in scoped_required else marker not in present)
    ]
    unexpected = [
        marker
        for marker in forbidden
        if (marker in scoped_names if marker in scoped_forbidden else marker in present)
    ]
    return missing, unexpected


def _unavailable_operation_scope(scenario: str, reason: str) -> dict[str, Any]:
    return {
        "status": "UNAVAILABLE",
        "scenario": scenario,
        "track": None,
        "spans": [],
        "complete": False,
        "reason": reason,
    }


def _operation_scope(
    scenario: str,
    *,
    status: str,
    track: str | None,
    spans: list[dict[str, Any]],
    description: str,
    complete: bool,
    reason: str | None = None,
) -> dict[str, Any]:
    result: dict[str, Any] = {
        "status": status,
        "scenario": scenario,
        "track": track,
        "spans": spans,
        "complete": complete,
        "description": description,
    }
    if reason:
        result["reason"] = reason
    return result


def _scope_span(role: str, item: dict[str, Any]) -> dict[str, Any]:
    return {
        "role": role,
        "marker": item["name"],
        "id": item["id"],
        "start_ns": item["start"],
        "end_ns": item["end"],
    }


def _within_root(item: dict[str, Any], root: dict[str, Any]) -> bool:
    return (
        item["thread"] == root["thread"]
        and item["order"] >= root["order"]
        and item["start"] >= root["start"]
        and item["end"] <= root["end"]
    )


def _after_root(item: dict[str, Any], root: dict[str, Any]) -> bool:
    return (
        item["thread"] == root["thread"]
        and item["order"] > root["order"]
        and item["start"] >= root["end"]
    )


def _indices_within(
    normalized: list[dict[str, Any]],
    roots: list[dict[str, Any]],
) -> list[int]:
    return sorted(
        index
        for index, item in enumerate(normalized)
        if any(_within_root(item, root) for root in roots)
    )


def _missing_marker_issue(
    normalized: list[dict[str, Any]],
    marker: str,
    allowed_indices: list[int],
    scope_label: str,
) -> str:
    allowed = set(allowed_indices)
    occurrences = [
        (index, item)
        for index, item in enumerate(normalized)
        if item["name"] == marker
    ]
    if not occurrences:
        return f"Thiếu marker {marker!r} trong {scope_label}: marker không xuất hiện trong trace."
    outside = [item for index, item in occurrences if index not in allowed]
    if not outside:
        return f"Thiếu marker {marker!r} trong {scope_label}."
    samples = "; ".join(
        f"id={item['id']} track={item['thread']} [{item['start']:.0f}..{item['end']:.0f} ns]"
        for item in outside[:3]
    )
    extra = f" (+{len(outside) - 3} lần nữa)" if len(outside) > 3 else ""
    return (
        f"Thiếu marker {marker!r} trong {scope_label}: có {len(outside)} lần ngoài phạm vi "
        f"({samples}{extra}); marker ngoài khoảng/track khác không được tính."
    )


def _grid_unexpected(
    sections: dict[str, Any],
    forbidden: tuple[str, ...],
) -> list[str]:
    present = set(sections["by_marker"].keys())
    return [marker for marker in forbidden if marker in present]


def _evaluate_grid_scenario(
    normalized: list[dict[str, Any]],
    sections: dict[str, Any],
    scenario: str,
    required: tuple[str, ...],
    forbidden: tuple[str, ...],
) -> tuple[list[str], list[str], dict[str, Any], list[int], list[str]]:
    unexpected = _grid_unexpected(sections, forbidden)
    issues = [f"Marker không mong đợi xuất hiện trong trace: {marker!r}." for marker in unexpected]
    open_roots = [item for item in normalized if item["name"] == GRID_OPEN_MARKER]
    if len(open_roots) > 1:
        raise AnalyzeError(
            "AMBIGUOUS_SESSIONS",
            f"Có {len(open_roots)} root {GRID_OPEN_MARKER!r} trong cùng trace; "
            "không thể phân biệt thao tác mở lưới, hãy tách từng lượt hoặc chỉ giữ một lần mở.",
            EXIT_AMBIGUOUS,
        )
    if not open_roots:
        if scenario == "grid_filter":
            reason = (
                f"Thiếu root {GRID_OPEN_MARKER!r} nên không xác định được thứ tự mở lưới "
                "trước lượt lọc; không suy diễn phạm vi thao tác lọc."
            )
        elif scenario == "grid_select":
            reason = (
                f"Thiếu root {GRID_OPEN_MARKER!r} nên không xác định được thứ tự mở lưới "
                "trước switch; không suy diễn phạm vi thao tác chọn tab."
            )
        else:
            reason = (
                f"Thiếu root {GRID_OPEN_MARKER!r}; không có phạm vi thao tác mở lưới hợp lệ "
                "để kiểm tra marker."
            )
        missing = list(required)
        for marker in missing:
            issues.append(_missing_marker_issue(normalized, marker, [], "phạm vi thao tác lưới"))
        return (
            missing,
            unexpected,
            _unavailable_operation_scope(scenario, reason),
            [],
            issues,
        )

    open_root = open_roots[0]

    if scenario == "grid_open":
        operation_indices = _indices_within(normalized, [open_root])
        scoped_names = {normalized[index]["name"] for index in operation_indices}
        missing = [marker for marker in required if marker not in scoped_names]
        scope_label = (
            f"root {GRID_OPEN_MARKER!r} (track={open_root['thread']}, "
            f"[{open_root['start']:.0f}..{open_root['end']:.0f} ns])"
        )
        issues.extend(
            _missing_marker_issue(normalized, marker, operation_indices, scope_label)
            for marker in missing
        )
        description = (
            "Chỉ gồm root 'Summit open tab grid' và các section cùng track nằm trọn trong "
            "khoảng thời gian của root; không đòi hỏi parent_id trực tiếp nếu có section trung gian; "
            "marker sau root hoặc trên track khác không được tính."
        )
        scope = _operation_scope(
            scenario,
            status="AVAILABLE",
            track=open_root["thread"],
            spans=[_scope_span("open", open_root)],
            description=description,
            complete=not missing,
        )
        return missing, unexpected, scope, operation_indices, issues

    if scenario == "grid_filter":
        candidates = [
            item
            for item in normalized
            if item["name"] == GRID_FILTER_MARKER and _after_root(item, open_root)
        ]
        if len(candidates) > 1:
            raise AnalyzeError(
                "AMBIGUOUS_SESSIONS",
                f"Có {len(candidates)} lượt lọc 'Summit filter tab grid' sau khi mở lưới "
                f"trên track {open_root['thread']}; không thể phân biệt filter, "
                "hãy tách từng lượt hoặc dán truy vấn một lần vào ô lọc trống thay vì gõ nhiều lần.",
                EXIT_AMBIGUOUS,
            )
        if not candidates:
            missing = [marker for marker in required if marker != GRID_OPEN_MARKER]
            for marker in missing:
                issues.append(
                    _missing_marker_issue(
                        normalized,
                        marker,
                        [],
                        (
                            f"lượt lọc sau khi {GRID_OPEN_MARKER!r} kết thúc trên cùng track "
                            f"{open_root['thread']}"
                        ),
                    )
                )
            reason = (
                f"Không có {GRID_FILTER_MARKER!r} bắt đầu sau khi {GRID_OPEN_MARKER!r} "
                f"kết thúc trên cùng track {open_root['thread']}; "
                "không lấy marker lọc/kết quả nằm trong lúc mở hoặc khác track."
            )
            return (
                missing,
                unexpected,
                _unavailable_operation_scope(scenario, reason),
                [],
                issues,
            )

        filter_root = candidates[0]
        operation_indices = _indices_within(normalized, [filter_root])
        scoped_names = {normalized[index]["name"] for index in operation_indices}
        missing: list[str] = []
        for marker in required:
            if marker == GRID_OPEN_MARKER:
                continue
            if marker == GRID_FILTER_MARKER:
                continue
            if marker not in scoped_names:
                missing.append(marker)
        scope_label = (
            f"root lọc {GRID_FILTER_MARKER!r} (track={filter_root['thread']}, "
            f"[{filter_root['start']:.0f}..{filter_root['end']:.0f} ns])"
        )
        issues.extend(
            _missing_marker_issue(normalized, marker, operation_indices, scope_label)
            for marker in missing
        )
        description = (
            "Chỉ gồm lượt lọc 'Summit filter tab grid' và các section cùng track nằm trọn trong "
            "khoảng thời gian của root lọc; không ép lượt lọc nằm trong root/show mở lưới (chỉ cần "
            "bắt đầu sau khi root mở kết thúc trên cùng track); không gồm chi phí mở lưới/dựng thẻ "
            "lần đầu (root 'Summit open tab grid' chỉ là điều kiện thứ tự trước)."
        )
        scope = _operation_scope(
            scenario,
            status="AVAILABLE",
            track=filter_root["thread"],
            spans=[_scope_span("filter", filter_root)],
            description=description,
            complete=not missing,
        )
        return missing, unexpected, scope, operation_indices, issues

    # grid_select
    candidates = [
        item
        for item in normalized
        if item["name"] == GRID_SWITCH_MARKER and _after_root(item, open_root)
    ]
    if len(candidates) > 1:
        raise AnalyzeError(
            "AMBIGUOUS_SESSIONS",
            f"Có {len(candidates)} ứng viên switch 'Summit switch active tab' sau khi mở lưới "
            f"trên track {open_root['thread']}; không thể phân biệt switch, hãy tách từng lượt "
            "hoặc chỉ giữ một lần chọn tab sau khi mở xong.",
            EXIT_AMBIGUOUS,
        )
    if not candidates:
        open_indices = _indices_within(normalized, [open_root])
        open_names = {normalized[index]["name"] for index in open_indices}
        missing = []
        for marker in required:
            if marker == GRID_OPEN_MARKER:
                continue
            if marker == GRID_SWITCH_MARKER:
                missing.append(marker)
            elif marker not in open_names:
                missing.append(marker)
        scope_label = (
            f"switch sau khi {GRID_OPEN_MARKER!r} kết thúc trên cùng track {open_root['thread']}"
        )
        for marker in missing:
            allowed = [] if marker == GRID_SWITCH_MARKER else open_indices
            issues.append(_missing_marker_issue(normalized, marker, allowed, scope_label))
        description = (
            "Không thấy 'Summit switch active tab' bắt đầu sau khi 'Summit open tab grid' "
            f"kết thúc trên cùng track {open_root['thread']}; chỉ xác nhận thứ tự quan sát được, "
            "không khẳng định nguyên nhân nếu thiếu tín hiệu."
        )
        scope = _operation_scope(
            scenario,
            status="INCOMPLETE",
            track=open_root["thread"],
            spans=[_scope_span("open", open_root)],
            description=description,
            complete=False,
            reason=description,
        )
        return missing, unexpected, scope, open_indices, issues

    switch_root = candidates[0]
    operation_indices = _indices_within(normalized, [open_root, switch_root])
    scoped_names = {normalized[index]["name"] for index in operation_indices}
    missing = [marker for marker in required if marker not in scoped_names]
    scope_label = (
        f"phạm vi mở lưới + switch (track={open_root['thread']}, "
        f"open [{open_root['start']:.0f}..{open_root['end']:.0f} ns], "
        f"switch [{switch_root['start']:.0f}..{switch_root['end']:.0f} ns])"
    )
    issues.extend(
        _missing_marker_issue(normalized, marker, operation_indices, scope_label)
        for marker in missing
    )
    description = (
        "Chỉ xác nhận thứ tự quan sát được: 'Summit switch active tab' bắt đầu sau khi "
        "'Summit open tab grid' kết thúc trên cùng track; không khẳng định nguyên nhân nếu thiếu "
        "tín hiệu. Phạm vi thao tác gồm phần mở lưới và phần switch quan sát được."
    )
    scope = _operation_scope(
        scenario,
        status="AVAILABLE",
        track=open_root["thread"],
        spans=[
            _scope_span("open", open_root),
            _scope_span("switch", switch_root),
        ],
        description=description,
        complete=not missing,
    )
    return missing, unexpected, scope, operation_indices, issues


def _evaluate_scenario_scope(
    raw_sections: Any,
    sections: dict[str, Any],
    scenario: str,
    required: tuple[str, ...],
    forbidden: tuple[str, ...],
) -> tuple[
    list[str],
    list[str],
    dict[str, Any],
    dict[str, Any] | None,
    list[str],
]:
    normalized = normalize_sections(raw_sections)
    if scenario in GRID_SCENARIOS:
        missing, unexpected, scope, operation_indices, issues = _evaluate_grid_scenario(
            normalized, sections, scenario, required, forbidden
        )
    else:
        missing, unexpected = _evaluate_scenario_markers_legacy(
            normalized, sections, scenario, required, forbidden
        )
        operation_indices = []
        if scenario == "generic":
            reason = (
                "Kịch bản generic không xác định một thao tác đơn nhất; "
                "`sections` là thống kê toàn bộ trace."
            )
        elif scenario in ("swipe_no_target", "swipe_with_target", "pause_save", "save_instance_state", "p1_pool_survey"):
            reason = (
                f"FIX02 chưa mở rộng tách phạm vi thao tác cho kịch bản {scenario!r}; "
                "`sections` vẫn là thống kê toàn bộ trace và kiểm tra marker giữ hành vi hiện có. "
                "Cần rà tương tự trước khi dùng số liệu làm độ trễ thao tác."
            )
        else:
            reason = (
                f"Kịch bản {scenario!r} giữ kiểm tra phạm vi phiên restore hiện có; "
                "FIX02 chưa tách operation_sections cho kịch bản này."
            )
        scope = _unavailable_operation_scope(scenario, reason)
        issues = []
        if missing:
            issues.append("Thiếu marker bắt buộc: " + ", ".join(missing))
        if unexpected:
            issues.append("Marker không mong đợi: " + ", ".join(unexpected))
    operation_sections = (
        build_section_stats([raw_sections[index] for index in operation_indices])
        if operation_indices
        else None
    )
    return missing, unexpected, scope, operation_sections, issues


def _evaluate_scenario_markers(
    raw_sections: Any,
    sections: dict[str, Any],
    scenario: str,
    required: tuple[str, ...],
    forbidden: tuple[str, ...],
) -> tuple[list[str], list[str]]:
    missing, unexpected, _scope, _operation_sections, _issues = _evaluate_scenario_scope(
        raw_sections, sections, scenario, required, forbidden
    )
    return missing, unexpected


def _error_result(
    code: str,
    message: str,
    synthetic: bool,
    data_source: str,
    scenario: str,
    required_markers: tuple[str, ...] = (),
    forbidden_markers: tuple[str, ...] = (),
) -> dict[str, Any]:
    return {
        "schema": "summit-r3-summary-v1",
        "status": code,
        "synthetic": synthetic,
        "evidence_scope": "SYNTHETIC_NOT_ANDROID" if synthetic else "ANDROID_TRACE_UNAVAILABLE",
        "data_source": data_source,
        "scenario": scenario,
        "generated_at_utc": utc_now(),
        "required_markers": list(required_markers),
        "forbidden_markers": list(forbidden_markers),
        "missing_markers": [],
        "unexpected_markers": [],
        "validation_issues": [f"{code}: {message}"],
        "sections": None,
        "operation_sections": None,
        "operation_scope": _unavailable_operation_scope(scenario, message),
        "frames": None,
        "pss": None,
        "pss_samples": [],
        "measurement_scope": _measurement_scope(),
        "marker_semantics": _marker_semantics(),
        "error": {"code": code, "message": message},
        "warnings": [],
        "notes": [],
    }


def analyze_synthetic_data(data: Any, scenario: str, extra_required: list[str] | None = None) -> tuple[dict[str, Any], int]:
    required = _required_for(scenario, extra_required)
    forbidden = _forbidden_for(scenario, required)
    if not isinstance(data, dict):
        result = _error_result(
            "INVALID_INPUT", "Dữ liệu synthetic phải là JSON object", True, "synthetic", scenario, required, forbidden
        )
        return result, EXIT_TOOL_OR_DATA_ERROR
    if data.get("format") != "summit-r3-synthetic-v1" or data.get("synthetic") is not True:
        result = _error_result(
            "INVALID_INPUT",
            "Cần format=summit-r3-synthetic-v1 và synthetic=true để tránh nhầm với dữ liệu Android",
            True,
            "synthetic",
            scenario,
            required,
            forbidden,
        )
        return result, EXIT_TOOL_OR_DATA_ERROR
    raw_sections = data.get("sections")
    if not isinstance(raw_sections, list) or not raw_sections:
        result = _error_result(
            "EMPTY_TRACE", "Bộ dữ liệu synthetic không có section nào", True, "synthetic", scenario, required, forbidden
        )
        return result, EXIT_EMPTY
    try:
        sections = build_section_stats(raw_sections)
        missing, unexpected, operation_scope, operation_sections, validation_issues = _evaluate_scenario_scope(
            raw_sections, sections, scenario, required, forbidden
        )
        frames = summarize_frames(data.get("frames")) if "frames" in data else summarize_frames(None)
        pss_samples = normalize_pss_samples(data.get("pss")) if "pss" in data else []
        pss = summarize_pss(pss_samples)
    except AnalyzeError as error:
        result = _error_result(error.code, error.message, True, "synthetic", scenario, required, forbidden)
        return result, error.exit_code
    if missing:
        status = "INCOMPLETE_MISSING_MARKERS"
        exit_code = EXIT_MISSING_MARKERS
    elif unexpected:
        status = "UNEXPECTED_MARKERS"
        exit_code = EXIT_UNEXPECTED_MARKERS
    else:
        status = "OK"
        exit_code = EXIT_OK
    result = {
        "schema": "summit-r3-summary-v1",
        "status": status,
        "synthetic": True,
        "evidence_scope": "SYNTHETIC_NOT_ANDROID",
        "data_source": "synthetic",
        "scenario": scenario,
        "generated_at_utc": utc_now(),
        "required_markers": list(required),
        "forbidden_markers": list(forbidden),
        "missing_markers": missing,
        "unexpected_markers": unexpected,
        "validation_issues": validation_issues,
        "sections": sections,
        "operation_sections": operation_sections,
        "operation_scope": operation_scope,
        "frames": frames,
        "pss": pss,
        "pss_samples": pss_samples,
        "measurement_scope": _measurement_scope(),
        "marker_semantics": _marker_semantics(),
        "warnings": ["Dữ liệu tổng hợp chỉ kiểm thử parser/công cụ; KHÔNG phải bằng chứng hiệu năng Android."],
        "notes": _notes_for(sections, synthetic=True, operation_scope=operation_scope),
    }
    return result, exit_code
def fmt(value: Any) -> str:
    if value is None:
        return "N/A"
    if isinstance(value, float):
        return f"{value:.3f}".rstrip("0").rstrip(".") if "." in f"{value:.3f}" else f"{value:.3f}"
    return str(value)


def _write_json(path: Path, data: Any) -> None:
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2, sort_keys=False) + "\n", encoding="utf-8")


def _write_csv(path: Path, headers: list[str], rows: list[list[Any]]) -> None:
    with path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.writer(handle, lineterminator="\n")
        writer.writerow(headers)
        for row in rows:
            writer.writerow([fmt(value) for value in row])


def render_summary_markdown(result: dict[str, Any]) -> str:
    lines: list[str] = []
    lines.append("# Summit R3.0 · Tổng hợp một lượt")
    lines.append("")
    if result.get("synthetic"):
        lines.append("> **DỮ LIỆU TỔNG HỢP — KHÔNG PHẢI BẰNG CHỨNG HIỆU NĂNG ANDROID.**")
        lines.append("")
    lines.append(f"- Trạng thái: `{result.get('status')}`")
    lines.append(f"- Kịch bản: `{result.get('scenario')}`")
    lines.append(f"- Nguồn dữ liệu: `{result.get('data_source')}`")
    lines.append(f"- Phạm vi bằng chứng: `{result.get('evidence_scope')}`")
    lines.append(f"- Thời điểm UTC: `{result.get('generated_at_utc')}`")
    lines.append("")
    lines.append("## Phạm vi đo")
    lines.append("")
    lines.append(f"- FrameTimeline: {FRAMES_SCOPE_NOTE}")
    lines.append(f"- Section/marker: {EXCLUSIVE_SCOPE_NOTE}")
    lines.append(f"- Thao tác: {OPERATION_SCOPE_NOTE}")
    lines.append("- PSS: mỗi tệp --meminfo chỉ được chứa một mẫu; nhiều mẫu dùng nhiều tệp, không gộp/mượn heap.")
    scope = result.get("operation_scope")
    if scope:
        lines.append(f"- Phạm vi thao tác đang xét: status={scope.get('status')}; track={scope.get('track') or 'N/A'}; complete={scope.get('complete')}")
        if scope.get("description"):
            lines.append(f"  - {scope.get('description')}")
        if scope.get("reason") and scope.get("reason") != scope.get("description"):
            lines.append(f"  - Lý do: {scope.get('reason')}")
        for span in scope.get("spans") or []:
            lines.append(
                f"  - {span.get('role')}: `{span.get('marker')}` id={span.get('id')} "
                f"[{fmt(span.get('start_ns'))}..{fmt(span.get('end_ns'))} ns]"
            )
    lines.append("")
    required = result.get("required_markers") or []
    missing = result.get("missing_markers") or []
    forbidden = result.get("forbidden_markers") or []
    unexpected = result.get("unexpected_markers") or []
    lines.append("## Kiểm tra marker")
    lines.append("")
    if required:
        lines.append(f"- Marker bắt buộc: {len(required)}; thiếu: {len(missing)}")
        if missing:
            lines.append("- **Thiếu marker:** " + ", ".join(f"`{item}`" for item in missing))
    else:
        lines.append("- Không đặt marker bắt buộc cho kịch bản này.")
    if forbidden:
        lines.append(f"- Marker không được xuất hiện: {len(forbidden)}; xuất hiện ngoài mong đợi: {len(unexpected)}")
        if unexpected:
            lines.append("- **Marker không mong đợi:** " + ", ".join(f"`{item}`" for item in unexpected))
    validation_issues = result.get("validation_issues") or []
    if validation_issues:
        lines.append("- **Vấn đề kiểm tra:**")
        for issue in validation_issues:
            lines.append(f"  - {issue}")
    lines.append("")
    error = result.get("error")
    if error:
        lines.append("## Lỗi")
        lines.append("")
        lines.append(f"- `{error.get('code')}`: {error.get('message')}")
        lines.append("")
    sections = result.get("sections")
    if sections:
        lines.append("## Section Summit")
        lines.append("")
        lines.append(f"- Tổng số section: {sections.get('total_sections')} trên {sections.get('thread_count')} thread; độ sâu tối đa: {sections.get('max_depth')}")
        lines.append(f"- Tổng inclusive thô (có thể trùng cha/con): {fmt(sections.get('total_inclusive_ms'))} ms")
        lines.append(f"- Tổng exclusive cộng theo từng section/thread (không phải wall time): {fmt(sections.get('total_exclusive_ms'))} ms")
        if sections.get("coverage_note"):
            lines.append(f"- Phạm vi: {sections.get('coverage_note')}")
        lines.append(f"- Cặp sibling chồng lấn phát hiện: {sections.get('sibling_overlap_count')}")
        lines.append("")
        lines.append("| Marker | Số mẫu | Tổng inclusive (ms) | Tổng exclusive (ms) | p50 (ms) | p95 (ms) | Max (ms) | Thread |")
        lines.append("|---|---:|---:|---:|---:|---:|---:|---|")
        for name, item in sorted(sections.get("by_marker", {}).items()):
            lines.append(
                "| `{}` | {} | {} | {} | {} | {} | {} | {} |".format(
                    name,
                    item.get("count"),
                    fmt(item.get("total_inclusive_ms")),
                    fmt(item.get("total_exclusive_ms")),
                    fmt(item.get("p50_inclusive_ms")),
                    fmt(item.get("p95_inclusive_ms")),
                    fmt(item.get("max_inclusive_ms")),
                    ", ".join(item.get("threads") or []),
                )
            )
        lines.append("")
    operation_sections = result.get("operation_sections")
    if operation_sections:
        lines.append("## Section trong phạm vi thao tác")
        lines.append("")
        lines.append(
            "- Chỉ cộng các section thuộc phạm vi thao tác đang xét (cùng track, nằm trong span); "
            "không gồm marker dư bên ngoài; `sections` ở trên vẫn là toàn bộ trace. "
            "FrameTimeline vẫn là toàn bộ trace, không phải độ trễ của riêng thao tác."
        )
        lines.append(
            f"- Tổng số section: {operation_sections.get('total_sections')} trên "
            f"{operation_sections.get('thread_count')} thread; độ sâu tối đa: {operation_sections.get('max_depth')}"
        )
        lines.append(
            f"- Tổng inclusive thô (có thể trùng cha/con): {fmt(operation_sections.get('total_inclusive_ms'))} ms; "
            f"exclusive cộng theo section/thread: {fmt(operation_sections.get('total_exclusive_ms'))} ms"
        )
        lines.append("")
        lines.append("| Marker | Số mẫu | Tổng inclusive (ms) | Tổng exclusive (ms) | p50 (ms) | p95 (ms) | Max (ms) | Thread |")
        lines.append("|---|---:|---:|---:|---:|---:|---:|---|")
        for name, item in sorted(operation_sections.get("by_marker", {}).items()):
            lines.append(
                "| `{}` | {} | {} | {} | {} | {} | {} | {} |".format(
                    name,
                    item.get("count"),
                    fmt(item.get("total_inclusive_ms")),
                    fmt(item.get("total_exclusive_ms")),
                    fmt(item.get("p50_inclusive_ms")),
                    fmt(item.get("p95_inclusive_ms")),
                    fmt(item.get("max_inclusive_ms")),
                    ", ".join(item.get("threads") or []),
                )
            )
        lines.append("")
    elif scope and scope.get("status") == "UNAVAILABLE":
        lines.append("## Section trong phạm vi thao tác")
        lines.append("")
        lines.append("- Không tách được `operation_sections`; chỉ có `sections` toàn bộ trace.")
        lines.append("")
    frames = result.get("frames")
    if frames is not None:
        lines.append("## FrameTimeline")
        lines.append("")
        lines.append(f"- Số frame: {fmt(frames.get('surface_frames'))}; đã phân loại: {fmt(frames.get('classified_frames'))}; jank: {fmt(frames.get('janky_frames'))} ({fmt(frames.get('jank_percent'))}%); deadline missed: {fmt(frames.get('deadline_missed_frames'))}")
        lines.append(
            "- p50/p90/p95/longest (ms): {}/{}/{}/{}".format(
                fmt(frames.get("p50_ms")),
                fmt(frames.get("p90_ms")),
                fmt(frames.get("p95_ms")),
                fmt(frames.get("longest_ms")),
            )
        )
        if frames.get("p99_reliable"):
            lines.append(
                f"- p99 (ms): {fmt(frames.get('p99_ms'))} "
                f"(đủ {frames.get('sample_count')} mẫu; ngưỡng {frames.get('p99_min_samples')})"
            )
        else:
            p99_note = frames.get("p99_note") or "Không đủ mẫu; không báo cáo p99 đáng tin."
            lines.append(f"- p99 (ms): N/A — {p99_note}")
        lines.append(f"- Phạm vi FrameTimeline: {frames.get('scope_note') or FRAMES_SCOPE_NOTE}")
        if frames.get("note"):
            lines.append(f"- Ghi chú: {frames.get('note')}")
        lines.append("")
    pss = result.get("pss")
    if pss is not None:
        lines.append("## PSS")
        lines.append("")
        lines.append(f"- Số mẫu: {pss.get('sample_count')}; p50: {fmt(pss.get('p50_kb'))} kB; min/max: {fmt(pss.get('min_kb'))}/{fmt(pss.get('max_kb'))} kB; đầu/cuối: {fmt(pss.get('first_kb'))}/{fmt(pss.get('last_kb'))} kB; delta: {fmt(pss.get('delta_first_to_last_kb'))} kB")
        lines.append("- Phạm vi: mỗi tệp --meminfo là một mẫu; heap lấy đúng từ mẫu của chính tệp đó.")
        if pss.get("heap_latest_kb"):
            lines.append("- Heap rows gần nhất (kB): " + ", ".join(f"{k}={fmt(v)}" for k, v in sorted(pss["heap_latest_kb"].items())))
        lines.append("")
    elif sections is not None:
        lines.append("## PSS")
        lines.append("")
        lines.append("- N/A (không có mẫu).")
        lines.append("")
    warnings = result.get("warnings") or []
    if warnings:
        lines.append("## Cảnh báo")
        lines.append("")
        for warning in warnings:
            lines.append(f"- {warning}")
        lines.append("")
    notes = result.get("notes") or []
    if notes:
        lines.append("## Ghi chú")
        lines.append("")
        for note in notes:
            lines.append(f"- {note}")
        lines.append("")
    return "\n".join(lines).rstrip() + "\n"


def write_analysis_outputs(run_dir: Path, result: dict[str, Any]) -> None:
    run_dir.mkdir(parents=True, exist_ok=True)
    _write_json(run_dir / "summary.json", result)
    (run_dir / "summary.md").write_text(render_summary_markdown(result), encoding="utf-8")
    sections = result.get("sections")
    if sections:
        rows = []
        for name, item in sorted(sections.get("by_marker", {}).items()):
            rows.append(
                [
                    name,
                    item.get("count"),
                    item.get("total_inclusive_ms"),
                    item.get("total_exclusive_ms"),
                    item.get("p50_inclusive_ms"),
                    item.get("p95_inclusive_ms"),
                    item.get("max_inclusive_ms"),
                    "|".join(item.get("threads") or []),
                ]
            )
        _write_csv(
            run_dir / "sections.csv",
            ["marker", "count", "total_inclusive_ms", "total_exclusive_ms", "p50_inclusive_ms", "p95_inclusive_ms", "max_inclusive_ms", "threads"],
            rows,
        )
    operation_sections = result.get("operation_sections")
    if operation_sections:
        operation_rows = []
        for name, item in sorted(operation_sections.get("by_marker", {}).items()):
            operation_rows.append(
                [
                    name,
                    item.get("count"),
                    item.get("total_inclusive_ms"),
                    item.get("total_exclusive_ms"),
                    item.get("p50_inclusive_ms"),
                    item.get("p95_inclusive_ms"),
                    item.get("max_inclusive_ms"),
                    "|".join(item.get("threads") or []),
                ]
            )
        _write_csv(
            run_dir / "operation_sections.csv",
            ["marker", "count", "total_inclusive_ms", "total_exclusive_ms", "p50_inclusive_ms", "p95_inclusive_ms", "max_inclusive_ms", "threads"],
            operation_rows,
        )
    frames = result.get("frames")
    if frames is not None:
        headers = [
            "surface_frames",
            "classified_frames",
            "janky_frames",
            "deadline_missed_frames",
            "jank_percent",
            "p50_ms",
            "p90_ms",
            "p95_ms",
            "p99_ms",
            "longest_ms",
        ]
        _write_csv(run_dir / "frames.csv", headers, [[frames.get(h) for h in headers]])
    pss_samples = result.get("pss_samples") or []
    if pss_samples:
        _write_csv(
            run_dir / "pss.csv",
            ["label", "pss_kb"],
            [[sample.get("label"), sample.get("pss_kb")] for sample in pss_samples],
        )


def _sanitize_text(text: str, serial: str | None) -> str:
    if serial:
        text = text.replace(serial, "<device>")
    text = re.sub(r"https?://\S+", "<url>", text)
    text = re.sub(r"\b(?:\d{1,3}\.){3}\d{1,3}\b", "<ip>", text)
    text = re.sub(r"(?<![A-Za-z0-9_.-])/(?:[A-Za-z0-9_.-]+/?)+", "<path>", text)
    # Keep logs bounded and free of possible config or trace payload lines.
    return text[:20000]


def cmd_preflight(args: argparse.Namespace) -> int:
    required = set(args.require or [])
    report = build_preflight(args.serial, required)
    output = json.dumps(report, ensure_ascii=False, indent=2) + "\n"
    output_path: Path | None = None
    if args.output:
        output_path = ensure_outside_repo(Path(args.output), "tệp preflight")
        if output_path.exists() and output_path.is_dir():
            raise UsageError(f"--output phải là tệp, không phải thư mục: {output_path}")
        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_text(output, encoding="utf-8")
    else:
        sys.stdout.write(output)
    if not report["ok"]:
        detail = report.get("required_failures") or [issue["code"] for issue in report["issues"]]
        sys.stderr.write("Preflight BLOCKED: " + ", ".join(detail) + "\n")
        return EXIT_PREFLIGHT
    return EXIT_OK


def _save_error_run(
    run_dir: Path,
    scenario: str,
    error_code: str,
    message: str,
    warnings: list[str] | None = None,
) -> None:
    payload: dict[str, Any] = {
        "schema": "summit-r3-run-v1",
        "scenario": scenario,
        "status": error_code,
        "generated_at_utc": utc_now(),
        "error": {"code": error_code, "message": message},
        "synthetic": False,
    }
    if warnings:
        payload["warnings"] = list(warnings)
    _write_json(run_dir / "run.json", payload)


def cmd_capture(args: argparse.Namespace) -> int:
    scenario = args.scenario
    instructions = SCENARIOS[scenario]["description"]
    report = build_preflight(args.serial, {"capture"})
    if not report["ok"]:
        sys.stderr.write(json.dumps({"status": "PREFLIGHT_BLOCKED", "failures": report.get("required_failures"), "issues": report.get("issues")}, ensure_ascii=False) + "\n")
        return EXIT_PREFLIGHT

    adb_path = shutil.which("adb")
    assert adb_path is not None
    try:
        devices_proc = _run([adb_path, "devices", "-l"], timeout=10)
        devices = parse_adb_devices(devices_proc.stdout) if devices_proc.returncode == 0 else []
        chosen = select_device(devices, args.serial)
    except (SelectionError, OSError, subprocess.SubprocessError) as error:
        sys.stderr.write(f"Không chọn được thiết bị: {error}\n")
        return EXIT_PREFLIGHT
    serial = chosen["serial"]
    run_root = Path(args.run_root).expanduser() if args.run_root else default_results_root()
    try:
        run_dir = create_unique_run_dir(run_root, scenario)
    except UsageError as error:
        sys.stderr.write(str(error) + "\n")
        return EXIT_TOOL_OR_DATA_ERROR

    config = Path(args.config).expanduser().resolve() if args.config else PERFETTO_CONFIG
    if not config.is_file():
        _save_error_run(run_dir, scenario, "CONFIG_MISSING", "Thiếu cấu hình Perfetto")
        return EXIT_TOOL_OR_DATA_ERROR
    try:
        config_bytes = config.read_bytes()
    except FileNotFoundError:
        _save_error_run(run_dir, scenario, "CONFIG_MISSING", "Thiếu cấu hình Perfetto")
        return EXIT_TOOL_OR_DATA_ERROR
    except OSError:
        _save_error_run(
            run_dir, scenario, "CONFIG_READ_FAILED", "Không đọc được cấu hình Perfetto cục bộ"
        )
        return EXIT_TOOL_OR_DATA_ERROR

    remote_trace = f"{REMOTE_TRACE_DIR}/summit-r3-{secrets.token_hex(8)}.pftrace"
    local_trace = run_dir / "trace.pftrace"
    log_lines: list[str] = []
    warnings: list[str] = []
    error_code: str | None = None
    error_message = ""
    error_exit = EXIT_TOOL_OR_DATA_ERROR

    def record(step: str, proc: subprocess.CompletedProcess[str]) -> None:
        log_lines.append(f"## {step} (exit={proc.returncode})")
        if proc.stdout:
            log_lines.append(_sanitize_text(proc.stdout.strip(), serial))
        if proc.stderr:
            log_lines.append(_sanitize_text(proc.stderr.strip(), serial))

    def write_capture_log() -> None:
        (run_dir / "capture.log").write_text("\n".join(log_lines).rstrip() + "\n", encoding="utf-8")

    def discard_local_trace() -> None:
        try:
            local_trace.unlink(missing_ok=True)
        except OSError:
            warnings.append("Không xóa được tệp trace cục bộ dở dang")

    try:
        sys.stderr.write("Bắt đầu thu trace (cấu hình 20 giây). Thao tác trên thiết bị thử:\n" + instructions + "\n")
        sys.stderr.flush()
        try:
            capture = _run_capture(
                [
                    adb_path,
                    "-s",
                    serial,
                    "shell",
                    "-T",
                    "perfetto",
                    "--txt",
                    "-c",
                    "-",
                    "-o",
                    remote_trace,
                ],
                config_bytes,
                timeout=CAPTURE_TIMEOUT,
            )
        except subprocess.TimeoutExpired:
            log_lines.append(f"## perfetto capture (timeout={CAPTURE_TIMEOUT}s)")
            error_code = "PERFETTO_TIMEOUT"
            error_message = f"perfetto quá thời gian {CAPTURE_TIMEOUT} giây"
        except (OSError, subprocess.SubprocessError) as error:
            error_code = "ADB_FAILED"
            error_message = f"Lỗi chạy adb: {error.__class__.__name__}"
        else:
            record("perfetto capture", capture)
            if capture.returncode != 0:
                error_code = "PERFETTO_FAILED"
                error_message = f"perfetto thoát mã {capture.returncode}"

        if error_code is None:
            try:
                pull = _run(
                    [adb_path, "-s", serial, "pull", remote_trace, str(local_trace)],
                    timeout=PULL_TIMEOUT,
                )
            except subprocess.TimeoutExpired:
                discard_local_trace()
                error_code = "PULL_FAILED"
                error_message = f"adb pull quá thời gian {PULL_TIMEOUT} giây"
            except (OSError, subprocess.SubprocessError) as error:
                discard_local_trace()
                error_code = "PULL_FAILED"
                error_message = f"Lỗi chạy adb pull: {error.__class__.__name__}"
            else:
                record("pull trace", pull)
                if pull.returncode != 0:
                    discard_local_trace()
                    error_code = "PULL_FAILED"
                    error_message = f"adb pull thoát mã {pull.returncode}"
                elif not local_trace.is_file() or local_trace.stat().st_size == 0:
                    discard_local_trace()
                    error_code = "EMPTY_TRACE"
                    error_message = "Tệp trace rỗng hoặc thiếu sau khi kéo"
                    error_exit = EXIT_EMPTY
    finally:
        try:
            cleanup = _run(
                [adb_path, "-s", serial, "shell", "rm", "-f", remote_trace],
                timeout=CLEANUP_TIMEOUT,
            )
            if cleanup.returncode != 0:
                warnings.append(f"Không xóa được trace tạm trên thiết bị (exit={cleanup.returncode})")
        except subprocess.TimeoutExpired:
            warnings.append(f"Không xóa được trace tạm trên thiết bị (quá thời gian {CLEANUP_TIMEOUT} giây)")
        except (OSError, subprocess.SubprocessError) as error:
            warnings.append(f"Không xóa được trace tạm trên thiết bị ({error.__class__.__name__})")
        for warning in warnings:
            log_lines.append("Cảnh báo: " + warning)
        write_capture_log()

    if error_code is not None:
        _save_error_run(run_dir, scenario, error_code, error_message, warnings=warnings)
        return error_exit

    trace_bytes = local_trace.stat().st_size
    digest = hashlib.sha256(local_trace.read_bytes()).hexdigest()
    run_meta: dict[str, Any] = {
        "schema": "summit-r3-run-v1",
        "scenario": scenario,
        "status": "CAPTURED",
        "synthetic": False,
        "generated_at_utc": utc_now(),
        "trace_file": local_trace.name,
        "trace_bytes": trace_bytes,
        "trace_sha256": digest,
        "config": "tools/rendering-v4/perfetto.pbtxt" if config == PERFETTO_CONFIG else "custom-config",
        "policy": "Không cài APK, không xóa dữ liệu, không force-stop, không đổi cấu hình thiết bị.",
    }
    if warnings:
        run_meta["warnings"] = list(warnings)
    _write_json(run_dir / "run.json", run_meta)
    result, code = analyze_trace_path(local_trace, scenario, meminfo_paths=[Path(p) for p in (args.meminfo or [])])
    write_analysis_outputs(run_dir, result)
    run_meta["status"] = result["status"]
    run_meta["analysis_exit_code"] = code
    _write_json(run_dir / "run.json", run_meta)
    _write_result_diagnostics(result)
    sys.stdout.write(f"RUN_DIR={run_dir}\nSTATUS={result['status']}\n")
    return code


def _write_result_diagnostics(result: dict[str, Any]) -> None:
    error = result.get("error")
    if error:
        sys.stderr.write(f"{error.get('code')}: {error.get('message')}\n")
        return
    if result.get("status") == "OK":
        return
    missing = result.get("missing_markers") or []
    unexpected = result.get("unexpected_markers") or []
    prefix = str(result.get("status") or "NOT_OK")
    if missing:
        sys.stderr.write(f"{prefix}: thiếu marker: " + ", ".join(str(item) for item in missing) + "\n")
    if unexpected:
        sys.stderr.write(f"{prefix}: marker không mong đợi: " + ", ".join(str(item) for item in unexpected) + "\n")
    issues = result.get("validation_issues") or []
    if issues and not (missing or unexpected):
        for issue in issues:
            sys.stderr.write(f"{prefix}: {issue}\n")
    elif issues and (missing or unexpected):
        for issue in issues:
            if "Thiếu marker" not in issue and "Marker không mong đợi" not in issue:
                sys.stderr.write(f"{prefix}: {issue}\n")


def cmd_analyze(args: argparse.Namespace) -> int:
    label = args.label or Path(args.input or args.trace).stem or "analyze"
    out_root = Path(args.out_root).expanduser() if args.out_root else default_results_root()
    try:
        run_dir = create_unique_run_dir(out_root, label)
    except UsageError as error:
        sys.stderr.write(str(error) + "\n")
        return EXIT_TOOL_OR_DATA_ERROR

    if args.input:
        try:
            raw = Path(args.input).read_text(encoding="utf-8")
            data = json.loads(raw)
        except (OSError, UnicodeError, json.JSONDecodeError) as error:
            required = _required_for(args.scenario, args.require)
            forbidden = _forbidden_for(args.scenario, required)
            result = _error_result(
                "INVALID_INPUT",
                f"Không đọc/parse được JSON synthetic ({error.__class__.__name__})",
                True,
                "synthetic",
                args.scenario,
                required,
                forbidden,
            )
            write_analysis_outputs(run_dir, result)
            sys.stdout.write(f"RUN_DIR={run_dir}\nSTATUS={result['status']}\n")
            return EXIT_TOOL_OR_DATA_ERROR
        result, code = analyze_synthetic_data(data, args.scenario, args.require)
    else:
        result, code = analyze_trace_path(Path(args.trace), args.scenario, args.require, [Path(p) for p in (args.meminfo or [])])
    write_analysis_outputs(run_dir, result)
    _write_result_diagnostics(result)
    sys.stdout.write(f"RUN_DIR={run_dir}\nSTATUS={result['status']}\n")
    return code


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="summit_r3.py",
        description=(
            "Summit R3.0 — kiểm tra tiền điều kiện, thu trace trên thiết bị thử được chọn rõ ràng, "
            "và phân tích marker/FrameTimeline/PSS. Dữ liệu tổng hợp luôn được dán nhãn "
            "SYNTHETIC_NOT_ANDROID. Không tự cài APK, xóa dữ liệu, force-stop hay đổi cấu hình thiết bị."
        ),
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=(
            "Ví dụ:\n"
            "  python3 tools/performance/r3/summit_r3.py --help\n"
            "  python3 tools/performance/r3/summit_r3.py preflight --require parse --output ../preflight.json\n"
            "  python3 tools/performance/r3/summit_r3.py capture --serial <SERIAL> --scenario grid_open --run-root ../Summit-R3-runs\n"
            "  python3 tools/performance/r3/summit_r3.py analyze --input fixture.json --scenario grid_open --out-root ../Summit-R3-runs\n"
            "  python3 tools/performance/r3/summit_r3.py analyze --trace trace.pftrace --scenario grid_filter --out-root ../Summit-R3-runs\n"
        ),
    )
    sub = parser.add_subparsers(dest="command", required=True)

    preflight = sub.add_parser(
        "preflight",
        help="Kiểm tra thiết bị/công cụ/nguồn R2 và marker (không thay đổi thiết bị)",
        description="Kiểm tra adb thiết bị, trace_processor_shell, JDK/Gradle, marker tĩnh và mốc R2.",
    )
    preflight.add_argument("--serial", help="Serial thiết bị thử; bắt buộc khi có nhiều thiết bị")
    preflight.add_argument("--require", action="append", choices=REQUIRE_CHOICES, default=[], help="Điều kiện bắt buộc; lặp lại được")
    preflight.add_argument("--output", help="Ghi báo cáo JSON vào đường dẫn ngoài repo (không bắt buộc)")
    preflight.set_defaults(func=cmd_preflight)

    capture = sub.add_parser(
        "capture",
        help="Thu một Perfetto trace vào thư mục lượt mới ngoài repo rồi phân tích",
        description=(
            "Kiểm tra trước adb/thiết bị/trace_processor/perfetto; yêu cầu --serial khi nhiều thiết bị. "
            "Không cài, xóa dữ liệu, force-stop hay sửa cấu hình. Mỗi lượt tạo thư mục mới, log được lọc serial."
        ),
    )
    capture.add_argument("--serial", help="Serial thiết bị thử; bắt buộc khi có nhiều thiết bị")
    capture.add_argument("--scenario", required=True, choices=sorted(SCENARIOS.keys()))
    capture.add_argument("--run-root", help="Thư mục gốc chứa các lượt; phải ngoài repo (mặc định env SUMMIT_R3_RESULTS_DIR hoặc ../Summit-R3-runs)")
    capture.add_argument("--config", help="Cấu hình Perfetto thay thế (mặc định tools/rendering-v4/perfetto.pbtxt)")
    capture.add_argument("--meminfo", action="append", help="Tệp dumpsys meminfo (có thể lặp lại) để tổng hợp PSS cùng trace")
    capture.set_defaults(func=cmd_capture)

    analyze = sub.add_parser(
        "analyze",
        help="Phân tích trace thiết bị hoặc JSON synthetic; kiểm tra thiếu/rỗng marker",
        description=(
            "Tính thống kê marker không cộng trùng section lồng nhau, FrameTimeline p50/p90/p95/p99/jank "
            "và PSS; ghi summary.json/summary.md/CSV vào thư mục lượt mới ngoài repo. "
            "JSON synthetic phải có format=summit-r3-synthetic-v1 và synthetic=true."
        ),
    )
    source = analyze.add_mutually_exclusive_group(required=True)
    source.add_argument("--input", help="JSON synthetic (không phải dữ liệu Android)")
    source.add_argument("--trace", help="Tệp .pftrace từ thiết bị thử")
    analyze.add_argument("--scenario", default="generic", choices=sorted(SCENARIOS.keys()))
    analyze.add_argument("--require", action="append", default=[], metavar="MARKER", help="Marker bắt buộc bổ sung; lặp lại được")
    analyze.add_argument("--meminfo", action="append", help="Tệp dumpsys meminfo (có thể lặp lại) cho trace thiết bị")
    analyze.add_argument("--out-root", help="Thư mục gốc chứa các lượt; phải ngoài repo")
    analyze.add_argument("--label", help="Nhãn an toàn cho tên thư mục lượt")
    analyze.set_defaults(func=cmd_analyze)
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return int(args.func(args))
    except UsageError as error:
        sys.stderr.write(f"Lỗi sử dụng: {error}\n")
        return EXIT_TOOL_OR_DATA_ERROR
    except AnalyzeError as error:
        sys.stderr.write(f"{error.code}: {error.message}\n")
        return error.exit_code


if __name__ == "__main__":
    sys.exit(main())
