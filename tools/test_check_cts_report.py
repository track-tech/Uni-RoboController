# Copyright (c) 2026-2027 zbc
"""校验 tools/check_cts_report.py 的负例行为（mutant3 捕获载体）。

用法：
    python tools/test_check_cts_report.py
"""
from __future__ import annotations

import copy
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_cts_report as checker  # noqa: E402


def base_report() -> dict:
    cases = []
    for cid in checker.P0_DYNAMIC:
        cases.append({"id": cid, "status": "passed", "duration_ms": 10, "detail": ""})
    return {
        "schema": "urc-cts-report/v1",
        "suite": "dynamic",
        "target": "mock",
        "cases": cases,
        "summary": {"passed": len(cases), "failed": 0, "skipped": 0, "xfail": 0},
    }


def expect_fail(mutator, name: str) -> None:
    data = copy.deepcopy(base_report())
    mutator(data)
    errors = checker.check(data, checker.P0_DYNAMIC, "dynamic", "mock")
    if not errors:
        print(f"FAIL: {name} was accepted")
        sys.exit(1)


def main() -> int:
    base = base_report()
    if checker.check(base, checker.P0_DYNAMIC, "dynamic", "mock"):
        print("FAIL: valid report rejected")
        return 1

    expect_fail(lambda d: d.update(target="reference-agent"), "wrong target")
    expect_fail(lambda d: d["cases"].pop(), "missing P0 id")
    expect_fail(lambda d: d["cases"].append(copy.deepcopy(d["cases"][0])), "duplicate id")
    expect_fail(lambda d: d["summary"].update(skipped=1), "skipped summary")
    expect_fail(lambda d: d["cases"][0].update(status="failed"), "failed case")
    expect_fail(lambda d: d["cases"][0].update(duration_ms=0), "zero duration")

    print("check_cts_report negative tests ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
