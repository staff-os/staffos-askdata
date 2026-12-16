"""用合成测试样例检查验收校验器。变造样本仅用于测试。"""

import json
from pathlib import Path
from types import SimpleNamespace
import pytest
from quality import portal_pressure
from quality.verify_pilot import (
    evaluate_model,
    evaluate_pressure,
    evaluate_schedule,
    evaluate_tenants,
    evaluate_lab,
    evaluate_session,
)


def test_failed_holdout_is_not_accepted():
    first = json.loads(
        Path("tests/fixtures/P0-0.4.0/holdout.json").read_text(encoding="utf8")
    )
    with pytest.raises(SystemExit, match="问数回归未通过"):
        evaluate_model(first)
    first["items"][4]["correct"] = True
    with pytest.raises(SystemExit, match="判定不一致"):
        evaluate_model(first)


def load_fixture():
    return dict(
        users=20,
        start="2026-01-01T00:00:00+00:00",
        end="2026-01-01T00:30:00+00:00",
        cleanup=True,
        summary=dict(rule=dict(p95ms=51), model=dict(p95ms=51)),
        records=[
            dict(
                user=i,
                round=n,
                mode="rule" if n % 2 else "model",
                ok=True,
                http=200,
                ms=51,
                timeout=False,
                status="notCalled" if n % 2 else "ok",
            )
            for i in range(20)
            for n in range(150)
        ],
    )


def test_pressure_gate_checks_evidence():
    data = load_fixture()
    assert evaluate_pressure(data)["rule"]["p95ms"] == 51
    data["records"][0]["status"] = "notCalled"
    with pytest.raises(SystemExit, match="请求失败"):
        evaluate_pressure(data)
    data["records"].pop()
    with pytest.raises(SystemExit, match="样本不完整"):
        evaluate_pressure(data)


def test_pressure_gate_recomputes_p95():
    data = load_fixture()
    for row in data["records"][:200]:
        row["ms"] = 9001
    with pytest.raises(SystemExit, match="P95"):
        evaluate_pressure(data)
    data["end"] = "2026-01-01T00:29:59+00:00"
    with pytest.raises(SystemExit, match="时长"):
        evaluate_pressure(data)


def test_pressure_gate_checks_each_user_schedule():
    report = dict(**load_fixture(), duration=1800, interval=12)
    for row in report["records"]:
        row["offsetMs"] = row["round"] * 12000 + 1
        row["mode"] = "model" if (row["user"] + row["round"]) % 2 else "rule"
        row["status"] = "ok" if row["mode"] == "model" else "notCalled"
    evaluate_schedule(report)
    first, last = report["records"][:2]
    last["offsetMs"] = 0
    with pytest.raises(SystemExit, match="采样时刻"):
        evaluate_schedule(report)
    last["offsetMs"] = 12000
    for field in ("mode", "status"):
        first[field], last[field] = last[field], first[field]
    with pytest.raises(SystemExit, match="交替执行"):
        evaluate_schedule(report)


def test_tenant_gate_rejects_partial_proofs():
    jar = "a" * 64
    proof = dict(
        version="0.5.0",
        mode="private isolated StaffOS",
        host="192.0.2.60",
        cleanup=True,
        withoutDataPolicy=403,
        retiredBootstrap=403,
        services=dict.fromkeys(
            ["platform-iam", "platform-auth", "platform-gateway", "askdata-api"], jar
        ),
        records=[
            dict(
                tenant=t,
                portalTenant=t,
                cents=c,
                sameTenantShared=True,
                sameTenantReview=True,
                foreignVisible=False,
                foreign=dict.fromkeys(
                    ["render", "resume", "withdraw", "copy", "review", "followUp"], 409
                ),
            )
            for t, c in [(0, 111000000), (10, 222000000)]
        ],
    )

    def verify():
        evaluate_tenants(proof, proof["services"], jar, "0.5.0")

    verify()
    row = proof["records"][1]
    for field, invalid in [
        ("portalTenant", 0),
        ("foreignVisible", True),
        ("cents", 111000000),
    ]:
        old = row[field]
        row[field] = invalid
        with pytest.raises(SystemExit):
            verify()
        row[field] = old
    row["foreign"]["resume"] = 200
    with pytest.raises(SystemExit):
        verify()


def test_lab_edges_and_concurrent_evidence():
    path = Path("tests/fixtures/P0-0.5.0/tenant-lab.json")

    def original():
        return json.loads(path.read_text(encoding="utf8"))

    evaluate_lab(original())
    for area, metric in [
        ("西南/current", "net"),
        ("华东/current", "ratio"),
        ("合计/current", "refund"),
    ]:
        report = original()
        # 即使两端都被改成相同错误结果，也须与账本独立控制数核对。
        for source in ["sql", "app"]:
            report["sourceChecks"][source][area][metric] = 0
        with pytest.raises(SystemExit, match="账本"):
            evaluate_lab(report)
    for key in ["offline", "publishStale", "maskedCells", "restored"]:
        report = original()
        report["sourceChecks"][key] = 0
        with pytest.raises(SystemExit, match="断连"):
            evaluate_lab(report)
    for key, value in [("round", 1), ("http", 403), ("cents", 222000000)]:
        report = original()
        report["concurrent"][0][key] = value
        with pytest.raises(SystemExit, match="并发"):
            evaluate_lab(report)
    report = original()
    report["reload"]["displayedAfterRevoke"] = True
    with pytest.raises(SystemExit, match="并发"):
        evaluate_lab(report)


def test_public_regression_rejects_money_leak_or_followup_failure():
    path = Path("tests/fixtures/P0-0.5.0/holdout.json")
    for kind, change in [
        ("明确", {"current": -1}),
        ("歧义", {"hasData": True}),
        ("追问", {"model": "timeout"}),
    ]:
        report = json.loads(path.read_bytes())
        row = next(i for i in report["items"] if i["expected"]["kind"] == kind)
        actual = row["actual"]
        actual.get("steps", [actual])[-1].update(change)
        row["correct"] = False
        with pytest.raises(SystemExit, match="问数回归未通过"):
            evaluate_model(report)


def test_reject_unloaded_catalog_or_stale_view():
    sample = dict(
        initialSources=dict(http=200, source="lab-pg", object="ledger"),
        openBoard=dict(
            denied=403, cleared=True, retry=200, reopened=200, cents=222000000
        ),
    )
    evaluate_session(sample)
    for field, value in [
        ("denied", 200),
        ("cleared", False),
        ("retry", 403),
        ("reopened", 403),
        ("cents", 111000000),
    ]:
        with pytest.raises(SystemExit, match="已打开看板"):
            evaluate_session(
                {**sample, "openBoard": {**sample["openBoard"], field: value}}
            )
    sample["initialSources"]["object"] = ""
    with pytest.raises(SystemExit, match="数据源"):
        evaluate_session(sample)


def test_wait_for_sample_after_early_wakeup(monkeypatch):
    """提前醒来时继续等待，记录实际采样时刻，不修改校验器的容差。"""
    readings = iter([0, 11.984, 12.001, 24.020])
    waits = []
    clock = SimpleNamespace(perf_counter=readings.__next__, sleep=waits.append)
    monkeypatch.setattr(portal_pressure, "time", clock)
    assert portal_pressure.wait_until(12) == 12.001
    assert portal_pressure.wait_until(24) == 24.020
    assert waits == pytest.approx([12, 0.016])
