#!/usr/bin/env python3
import glob
import json
import os
import sys

from perfetto.trace_processor import TraceProcessor

OUT = sys.argv[1] if len(sys.argv) > 1 else "perf-out"


def rows(tp, sql):
    try:
        return list(tp.query(sql))
    except Exception as error:
        print(f"query failed: {error}")
        return []


def summarize(path):
    tp = TraceProcessor(trace=path)
    procs = rows(
        tp,
        "select upid, pid, name from process where name like '%archivetune%' or name like '%rukamori%' order by upid",
    )
    if not procs:
        procs = rows(
            tp,
            "select distinct p.upid, p.pid, p.name from thread t join process p using(upid) where t.name like '%rukamori%'",
        )
    if not procs:
        tp.close()
        return {"error": "app process not found"}
    upid = procs[0].upid
    pid = procs[0].pid
    bounds = rows(tp, "select start_ts, end_ts from trace_bounds")
    span_ms = (bounds[0].end_ts - bounds[0].start_ts) / 1e6 if bounds else 0
    threads = rows(
        tp,
        f"""
        select t.utid, t.tid, t.name, coalesce(sum(s.dur), 0) as running
        from thread t left join sched s on s.utid = t.utid
        where t.upid = {upid}
        group by t.utid order by running desc limit 12
        """,
    )
    main = next((t for t in threads if t.tid == pid), None)
    summary = {
        "process": procs[0].name,
        "trace_ms": round(span_ms, 1),
        "threads_running_ms": {f"{t.name}#{t.tid}": round(t.running / 1e6, 1) for t in threads},
    }
    if main is not None:
        top = rows(
            tp,
            f"""
            select s.name as name, count(*) as n, sum(s.dur) as total, max(s.dur) as worst
            from slice s join thread_track tt on s.track_id = tt.id
            where tt.utid = {main.utid} and s.depth = 0
            group by s.name order by total desc limit 20
            """,
        )
        summary["main_top_level"] = [
            {"name": r.name[:80], "n": r.n, "total_ms": round(r.total / 1e6, 1), "worst_ms": round(r.worst / 1e6, 1)}
            for r in top
        ]
        nested = rows(
            tp,
            f"""
            select s.name as name, count(*) as n, sum(s.dur) as total, max(s.dur) as worst
            from slice s join thread_track tt on s.track_id = tt.id
            where tt.utid = {main.utid} and s.depth > 0
            group by s.name order by total desc limit 30
            """,
        )
        summary["main_nested"] = [
            {"name": r.name[:80], "n": r.n, "total_ms": round(r.total / 1e6, 1), "worst_ms": round(r.worst / 1e6, 1)}
            for r in nested
        ]
        long_tasks = rows(
            tp,
            f"""
            select s.name as name, s.dur as dur
            from slice s join thread_track tt on s.track_id = tt.id
            where tt.utid = {main.utid} and s.depth = 0 and s.dur > 50000000
            order by s.dur desc limit 15
            """,
        )
        summary["main_over_50ms"] = [{"name": r.name[:80], "ms": round(r.dur / 1e6, 1)} for r in long_tasks]
    tp.close()
    return summary


results = {}
for path in sorted(glob.glob(os.path.join(OUT, "*.pftrace"))):
    name = os.path.basename(path)[: -len(".pftrace")]
    try:
        results[name] = summarize(path)
    except Exception as error:
        results[name] = {"error": str(error)}
    print(name, json.dumps(results[name])[:3000], flush=True)

json.dump(results, open(os.path.join(OUT, "trace_summary.json"), "w"), indent=2)
