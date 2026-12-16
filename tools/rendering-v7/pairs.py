"""Summarize consecutive exported lab runs for one scenario, preserving pair order."""
import re
import statistics
import sys
from pathlib import Path


def parse(path):
    lines = Path(path).read_text(encoding="utf-8-sig").splitlines()
    mode = re.match(r"Summit V7 ([ABCD]) · ", lines[0])
    if not mode:
        raise ValueError(f"{path}: invalid header")
    values = {}
    for line in lines:
        prefix = line.split()[0] if line else ""
        for key, value in re.findall(r"(\w+)=(-?\d+)", line):
            values[f"{prefix}_{key}" if prefix.endswith("_ns") else key] = int(value)
    if values["overflow"] or values["dropped_callbacks"] or not values["frames"]:
        raise ValueError(f"{path}: incomplete FrameMetrics, repeat run")
    if values["frames"] != values["total_ns_n"]:
        raise ValueError(f"{path}: missing frame durations")
    return mode[1], values


def compare(files):
    if len(files) < 6 or len(files) % 2:
        raise ValueError("Need at least three pairs, e.g. A1 B1 B2 A2 A3 B3")
    runs = [parse(file) for file in files]
    other = set(mode for mode, _ in runs) - {"A"}
    if len(other) != 1 or any(runs[i][0] == runs[i+1][0] for i in range(0, len(runs), 2)):
        raise ValueError("Each pair must contain A and the same candidate")
    for i, (mode, v) in enumerate(runs):
        print(i//2+1, mode, "frames", v["frames"], "seconds", round(v["elapsed_ns"]/1e9, 3),
              "miss/valid", v["deadline_misses"], v["valid_deadlines"],
              "record/effect hits", v["summit_v4_RECORD_HIT"], v["summit_v4_EFFECT_HIT"])
    for metric in ("total_ns", "draw_ns", "issue_ns", "gpu_ns"):
        for rank in (50, 95, 99):
            key = f"{metric}_p{rank}"
            if any(v.get(metric+"_n") != v["frames"] for _, v in runs):
                print(key, "NA")
                continue
            a, b = ([v[key]/1e6 for m, v in runs if m == name] for name in ("A", next(iter(other))))
            def summary(seq):
                return "/".join(f"{x:.3f}" for x in (min(seq), statistics.median(seq), max(seq)))
            print(metric[:-3], rank, "ms min/median/max", summary(a), summary(b),
                  "paired delta", summary([y-x for x, y in zip(a, b)]))


if __name__ == "__main__":
    compare(sys.argv[1:])
