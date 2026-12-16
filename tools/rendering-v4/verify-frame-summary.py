#!/usr/bin/env python3
"""Exercise the summary SQL with synthetic FrameTimeline rows, without a device."""
from pathlib import Path
import sqlite3

sql = Path(__file__).with_name("frame-summary.sql").read_text(encoding="utf-8")
with sqlite3.connect(":memory:") as trace:
    trace.executescript("""
        CREATE TABLE process(upid INTEGER, name TEXT);
        CREATE TABLE actual_frame_timeline_slice(
            upid INTEGER, surface_frame_token INTEGER, dur INTEGER, jank_type TEXT
        );
        INSERT INTO process VALUES (1, 'com.example.webedge'), (2, 'com.example.webedge:renderer');
    """)
    assert trace.execute(sql).fetchone() == (0, 0, 0, 0, None, None, None, None, None, None)
    trace.executemany(
        "INSERT INTO actual_frame_timeline_slice VALUES (1, ?, ?, ?)",
        [(token, token * 10**6, "Unknown" if token == 1 else "None") for token in range(1, 101)],
    )
    trace.executescript("""
        INSERT INTO actual_frame_timeline_slice VALUES
            (1, 100, 90000000, 'App Deadline Missed'),
            (1, 100, 91000000, 'SurfaceFlinger GPU Deadline Missed'),
            (1, 50, 50000000, 'Prediction Error'),
            (1, -1, 1000000000, 'App Deadline Missed'),
            (1, 101, -1, 'App Deadline Missed'),
            (2, 1, 1000000000, 'App Deadline Missed');
    """)
    assert trace.execute(sql).fetchone() == (100, 99, 2, 1, 2.02, 50.0, 90.0, 95.0, 99.0, 100.0)
print("PASS FrameTimeline SQL smoke: empty trace, thresholds, duplicate token and process filtering")
