#!/usr/bin/env python3
"""Run a CI command unchanged while sampling dedicated-runner CPU and memory."""
import json
import os
from pathlib import Path
import subprocess
import sys
import time


def sample():
    if not Path("/proc/stat").exists():
        return None
    fields = [int(value) for value in Path("/proc/stat").read_text().splitlines()[0].split()[1:9]]
    memory = dict(line.split(":", 1) for line in Path("/proc/meminfo").read_text().splitlines())
    total_memory = int(memory["MemTotal"].split()[0])
    available = int(memory["MemAvailable"].split()[0])
    return sum(fields), fields[3] + fields[4], total_memory, available


def main():
    output = Path(sys.argv[1])
    started = time.monotonic()
    first = sample()
    minimum_available = first[3] if first else None
    child = subprocess.Popen(sys.argv[2:])
    while child.poll() is None:
        current = sample()
        if current:
            minimum_available = min(minimum_available, current[3])
        time.sleep(0.25)
    last = sample()
    report = {"wall_seconds": round(time.monotonic() - started, 3), "exit_code": child.returncode}
    if first and last:
        elapsed_cpu = last[0] - first[0]
        busy_cpu = elapsed_cpu - (last[1] - first[1])
        report.update(
            logical_cpus=os.cpu_count(),
            runner_average_busy_cores=round(busy_cpu / elapsed_cpu * os.cpu_count(), 3) if elapsed_cpu else 0,
            runner_peak_used_memory_kib=first[2] - minimum_available,
            runner_total_memory_kib=first[2],
        )
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n")
    print("CI runner resource sample: " + json.dumps(report), flush=True)
    return child.returncode


if __name__ == "__main__":
    raise SystemExit(main())
