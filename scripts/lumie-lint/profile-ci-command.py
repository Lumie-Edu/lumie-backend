#!/usr/bin/env python3
"""Run an unchanged CI command with host, cgroup and JVM resource telemetry."""
import datetime
import json
import os
import statistics
from pathlib import Path
import subprocess
import sys
import time

CPU_FIELDS = ("user", "nice", "system", "idle", "iowait", "irq", "softirq", "steal")


def read(path):
    try:
        return Path(path).read_text()
    except (OSError, UnicodeError):
        return ""


def pairs(path):
    result = {}
    for line in read(path).splitlines():
        fields = line.split()
        if len(fields) == 2:
            try:
                result[fields[0]] = int(fields[1])
            except ValueError:
                pass
    return result


def frequencies():
    result = {}
    for policy in Path("/sys/devices/system/cpu/cpufreq").glob("policy*"):
        result[policy.name] = {
            key: read(policy / key).strip() or None
            for key in ("scaling_cur_freq", "cpuinfo_cur_freq", "scaling_min_freq",
                        "scaling_max_freq", "cpuinfo_max_freq", "scaling_governor", "scaling_driver")
        }
    # Most hosted VMs do not expose cpufreq. Preserve absence rather than infer a clock.
    mhz = [line.split(":", 1)[1].strip() for line in read("/proc/cpuinfo").splitlines()
           if line.startswith("cpu MHz")]
    return {"policies_khz": result, "cpuinfo_mhz": mhz}


def cgroups():
    root = Path("/sys/fs/cgroup")
    relative = next((line[3:] for line in read("/proc/self/cgroup").splitlines()
                     if line.startswith("0::")), "")
    current = root / relative.lstrip("/")
    if not current.exists():
        current = root
    result = {}
    while current.is_relative_to(root):
        if (current / "cpu.stat").exists():
            result[str(current)] = {
                "cpu_max": read(current / "cpu.max").strip(),
                "cpu_stat": pairs(current / "cpu.stat"),
                "memory_events": pairs(current / "memory.events"),
            }
        if current == root:
            break
        current = current.parent
    return result


def pressure():
    result = {}
    for resource in ("cpu", "io", "memory"):
        result[resource] = {}
        for line in read(f"/proc/pressure/{resource}").splitlines():
            fields = line.split()
            values = dict(item.split("=", 1) for item in fields[1:])
            result[resource][fields[0]] = int(values["total"])
    return result


def disks():
    result = {}
    for line in read("/proc/diskstats").splitlines():
        f = line.split()
        if len(f) >= 14 and not f[2].startswith(("loop", "ram")) and (Path("/sys/block") / f[2]).exists():
            result[f[2]] = {"read_bytes": int(f[5]) * 512, "write_bytes": int(f[9]) * 512,
                            "io_ms": int(f[12]), "weighted_io_ms": int(f[13])}
    return result


def thread_samples(directory):
    result = {}
    ticks = os.sysconf("SC_CLK_TCK")
    schedstats = read("/proc/sys/kernel/sched_schedstats").strip() == "1"
    for thread in (directory / "task").glob("[0-9]*"):
        raw = read(thread / "stat")
        if ")" not in raw:
            continue
        f = raw[raw.rfind(")") + 2:].split()
        if len(f) < 20:
            continue
        scheduler = read(thread / "schedstat").split()
        result[f"{thread.name}:{f[19]}"] = {
            "name": raw[raw.find("(") + 1:raw.rfind(")")],
            "cpu_seconds": (int(f[11]) + int(f[12])) / ticks,
            "runqueue_seconds": int(scheduler[1]) / 1e9 if schedstats and len(scheduler) >= 2 else None,
        }
    return result


def cpu_calibration():
    # Effective throughput, not MHz: hosted VMs commonly hide the physical clock.
    iterations = 2_000_000
    affinity = os.sched_getaffinity(0) if hasattr(os, "sched_getaffinity") else None
    samples = []
    pinned = False
    def operation():
        return sum(value * value for value in range(iterations))
    try:
        if affinity:
            try:
                os.sched_setaffinity(0, {min(affinity)})
                pinned = True
            except OSError:
                pass
        operation()  # Warm the same Python bytecode before measuring.
        for _ in range(3):
            wall, cpu = time.perf_counter(), time.process_time()
            checksum = operation()
            samples.append({"wall_seconds": time.perf_counter() - wall,
                            "cpu_seconds": time.process_time() - cpu, "checksum": checksum})
    finally:
        if pinned:
            os.sched_setaffinity(0, affinity)
    return {"algorithm": "python-int-squares-v1", "iterations": iterations,
            "python": sys.version, "pinned_cpu": min(affinity) if pinned else None,
            "samples": samples, "median_wall_seconds": statistics.median(s["wall_seconds"] for s in samples),
            "median_cpu_seconds": statistics.median(s["cpu_seconds"] for s in samples)}


def java_processes(identities, include_threads=False):
    result = {}
    ticks = os.sysconf("SC_CLK_TCK")
    for directory in Path("/proc").glob("[0-9]*"):
        if read(directory / "comm").strip() != "java":
            continue
        raw = read(directory / "stat")
        if ")" not in raw:
            continue
        f = raw[raw.rfind(")") + 2:].split()
        if len(f) < 22:
            continue
        identity = f"{directory.name}:{f[19]}"  # PID plus start time prevents PID reuse.
        if identity not in identities:
            args = read(directory / "cmdline")
            environment = read(directory / "environ")
            label = next((item.split("=", 1)[1] for item in environment.split("\0")
                          if item.startswith("LUMIE_CI_TEST_TASK=")), None)
            identities[identity] = {
                "pid": int(directory.name), "started_boot_seconds": int(f[19]) / ticks,
                "test_task": label,
                "role": "test" if label else "gradle-daemon" if "GradleDaemon" in args else "java",
                "heap_flags": [a for a in args.split("\0") if a.startswith(("-Xmx", "-Xms"))],
                "jit_flags": [a for a in args.split("\0") if a.startswith("-XX:TieredStopAtLevel=")],
            }
        result[identity] = {"cpu_seconds": (int(f[11]) + int(f[12])) / ticks,
                            "minor_faults": int(f[7]), "major_faults": int(f[9]),
                            "rss_kib": int(f[21]) * os.sysconf("SC_PAGE_SIZE") / 1024,
                            "threads": int(f[17]), "state": f[0],
                            "io": pairs(directory / "io"),
                            "thread_samples": thread_samples(directory) if include_threads else {}}
    return result


def sample(identities, include_threads=False):
    raw = read("/proc/stat")
    if not raw:
        return None
    fields = [int(value) for value in raw.splitlines()[0].split()[1:9]]
    memory = dict(line.split(":", 1) for line in read("/proc/meminfo").splitlines())
    return {
        "utc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "monotonic": time.monotonic(), "cpu_ticks": dict(zip(CPU_FIELDS, fields)),
        "memory_total_kib": int(memory["MemTotal"].split()[0]),
        "memory_available_kib": int(memory["MemAvailable"].split()[0]),
        "frequency": frequencies(), "pressure_us": pressure(), "disks": disks(),
        "cgroups": cgroups(), "java": java_processes(identities, include_threads),
    }


def cpu_delta(first, last):
    values = {k: max(0, last[k] - first[k]) for k in CPU_FIELDS}
    total = sum(values.values())
    actual = sum(values[k] for k in ("user", "nice", "system", "irq", "softirq"))
    return {
        "ticks": values,
        "percent": {k: round(v / total * 100, 3) if total else 0 for k, v in values.items()},
        "actual_busy_cores": round(actual / total * os.cpu_count(), 3) if total else 0,
        "steal_cores": round(values["steal"] / total * os.cpu_count(), 3) if total else 0,
        "iowait_cores": round(values["iowait"] / total * os.cpu_count(), 3) if total else 0,
    }


def runner_metadata():
    try:
        cpu = subprocess.run(["lscpu", "--json"], capture_output=True, text=True, check=False)
        lscpu = json.loads(cpu.stdout) if cpu.returncode == 0 else {"unavailable": cpu.stderr.strip()}
    except (OSError, ValueError) as error:
        lscpu = {"unavailable": str(error)}
    model = sorted({line.strip() for line in read("/proc/cpuinfo").splitlines()
                    if ":" in line and line.split(":", 1)[0].strip() in
                    {"model name", "CPU implementer", "CPU architecture", "CPU variant", "CPU part", "CPU revision", "Hardware"}})
    return {"logical_cpus": os.cpu_count(),
            "affinity_cpus": len(os.sched_getaffinity(0)) if hasattr(os, "sched_getaffinity") else None,
            "lscpu": lscpu, "cpuinfo_model": model, "frequency": frequencies(),
            "kernel": list(os.uname()), "cgroups": cgroups(),
            "clock_ticks_per_second": os.sysconf("SC_CLK_TCK"),
            "schedstat_enabled": read("/proc/sys/kernel/sched_schedstats").strip() or None,
            "cpu_calibration": cpu_calibration(),
            "gradle_opts": os.environ.get("GRADLE_OPTS"),
            "java_tool_options": os.environ.get("JAVA_TOOL_OPTIONS")}


def main():
    if sys.argv[1] == "--runner":
        output = Path(sys.argv[2])
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(runner_metadata(), indent=2) + "\n")
        print(output.read_text())
        return 0
    output = Path(sys.argv[1])
    output.parent.mkdir(parents=True, exist_ok=True)
    started = time.monotonic()
    profiler_cpu = time.process_time()
    identities, process_totals = {}, {}
    detailed = os.environ.get("PROFILE_FULL_RUN") == "true"
    first = previous = sample(identities, detailed)
    next_threads = time.monotonic() + 1
    last_threads = {(pid, tid): value for pid, process in (first["java"] if first else {}).items()
                    for tid, value in process["thread_samples"].items()}
    last_java = dict(first["java"]) if first else {}
    minimum_available = first["memory_available_kib"] if first else None
    timeline = output.with_suffix(".samples.jsonl")
    with timeline.open("w") as stream:
        if first:
            stream.write(json.dumps(first) + "\n")
        child = subprocess.Popen(sys.argv[2:])
        while True:
            include_threads = detailed and time.monotonic() >= next_threads
            current = sample(identities, include_threads)
            if include_threads:
                next_threads = time.monotonic() + 1
            if current:
                minimum_available = min(minimum_available, current["memory_available_kib"])
                current["interval_cpu"] = cpu_delta(previous["cpu_ticks"], current["cpu_ticks"])
                for key, value in current["java"].items():
                    old = last_java.get(key, {})
                    totals = process_totals.setdefault(key, {"cpu_seconds": 0, "peak_rss_kib": 0,
                                                            "minor_faults": 0, "major_faults": 0})
                    for field in ("cpu_seconds", "minor_faults", "major_faults"):
                        totals[field] += max(0, value[field] - old.get(field, 0))
                    totals["peak_rss_kib"] = max(totals["peak_rss_kib"], value["rss_kib"])
                    for tid, thread in value["thread_samples"].items():
                        prior = last_threads.get((key, tid), {})
                        by_name = totals.setdefault("thread_cpu_seconds_by_name", {})
                        name = thread["name"]
                        by_name[name] = by_name.get(name, 0) + max(0, thread["cpu_seconds"] - prior.get("cpu_seconds", 0))
                        if thread["runqueue_seconds"] is not None:
                            queues = totals.setdefault("thread_runqueue_seconds_by_name", {})
                            queues[name] = queues.get(name, 0) + max(0, thread["runqueue_seconds"] - (prior.get("runqueue_seconds") or 0))
                        last_threads[(key, tid)] = thread
                    last_java[key] = value
                stream.write(json.dumps(current) + "\n")
                previous = current
            if child.poll() is not None:
                break
            time.sleep(0.5)
    report = {"wall_seconds": round(time.monotonic() - started, 3), "exit_code": child.returncode,
              "profiler_cpu_seconds": round(time.process_time() - profiler_cpu, 3)}
    if first and previous:
        report.update(cpu_delta(first["cpu_ticks"], previous["cpu_ticks"]))
        report.update(logical_cpus=os.cpu_count(),
                      runner_peak_used_memory_kib=first["memory_total_kib"] - minimum_available,
                      runner_total_memory_kib=first["memory_total_kib"],
                      first=first, last=previous,
                      java_processes={k: dict(identities[k], **v) for k, v in process_totals.items()})
    output.write_text(json.dumps(report, indent=2) + "\n")
    print("CI resource report: " + str(output) + "; wall_seconds=" + str(report["wall_seconds"]))
    return child.returncode


if __name__ == "__main__":
    raise SystemExit(main())
