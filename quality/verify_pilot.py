"""验收证据的机器检查。不会改写人工签收记录。"""

import argparse
from datetime import datetime
from hashlib import sha256
from pathlib import Path
import json

if __package__:
    from .marking import regression_verdict, summarize
    from .check import contract, junit, require
else:
    from marking import regression_verdict, summarize
    from check import contract, junit, require


def evaluate_model(report):
    raw = Path("quality/p0-heldout-v1.json").read_bytes()
    require(report["sha256"] == sha256(raw).hexdigest(), "合成回归题摘要不一致")
    items = report["items"]
    require(
        len(items) == 120 and [x["expected"] for x in items] == json.loads(raw),
        "题号或答案缺失",
    )
    verdicts = {}
    for i, row in enumerate(items, 1):
        require(row["index"] == i, "回归题编号错误")
        verdicts[i] = regression_verdict(row["expected"], row["actual"])
        require(verdicts[i]["correct"] is row["correct"], f"题号 {i} 判定不一致")
    result = summarize(verdicts)
    require(result["passed"], f"问数回归未通过 {result}")
    return result["correct"]


def evaluate_pressure(report):
    duration = (
        datetime.fromisoformat(report["end"]) - datetime.fromisoformat(report["start"])
    ).total_seconds()
    require(
        duration >= 1800 and report["users"] == 20 and report["cleanup"],
        "压测时长、用户数或清理状态异常",
    )
    rows = report["records"]
    require(
        len(rows) == 3000
        and {(r["user"], r["round"]) for r in rows}
        == {(i, n) for i in range(20) for n in range(150)},
        "压测样本不完整",
    )
    for mode, threshold in [("rule", 2000), ("model", 8000)]:
        group = [r for r in rows if r["mode"] == mode]
        require(
            len(group) == 1500
            and all(
                r["ok"]
                and r["http"] == 200
                and not r["timeout"]
                and r["ms"] > 0
                and r["status"] == ("ok" if mode == "model" else "notCalled")
                for r in group
            ),
            mode + " 请求失败或缺失",
        )
        p95 = sorted(r["ms"] for r in group)[1424]
        require(
            p95 == report["summary"][mode]["p95ms"] and p95 <= threshold,
            mode + " P95 异常",
        )
    return report["summary"]


def evaluate_schedule(report):
    """带单次起跑时间的候选制品，额外检查每位用户的节奏和解析模式。"""
    stats = evaluate_pressure(report)
    require(report["duration"] == 1800 and report["interval"] == 12, "压测参数异常")
    for row in report["records"]:
        mode = "model" if (row["round"] + row["user"]) % 2 else "rule"
        require(row["mode"] == mode, "用户请求未按计划交替执行")
        delay = row["offsetMs"] - 12000 * row["round"]
        require(0 <= delay < 12000, "压测采样时刻异常")
    return stats


def evaluate_tenants(lab, pilot, jar, version):
    components = {"platform-iam", "platform-auth", "platform-gateway", "askdata-api"}
    require(
        lab["version"] == version
        and lab["mode"] == "private isolated StaffOS"
        and lab["host"] == "192.0.2.60"
        and lab["cleanup"] is True
        and lab["withoutDataPolicy"] == lab["retiredBootstrap"] == 403
        and lab["services"] == pilot
        and set(pilot) == components
        and pilot["askdata-api"] == jar
        and all(len(value) == 64 for value in pilot.values()),
        "隔离环境的服务制品或清理状态不匹配",
    )
    records = lab["records"]
    require(len(records) == 2, "双向租户验证记录缺失")
    for row, tenant, cents in zip(records, [0, 10], [111000000, 222000000]):
        require(
            row["tenant"] == row["portalTenant"] == tenant
            and row["cents"] == cents
            and row["sameTenantReview"] is True
            and row["sameTenantShared"] is True
            and row["foreignVisible"] is False
            and row["foreign"]
            == dict.fromkeys(
                ["render", "resume", "withdraw", "copy", "review", "followUp"], 409
            ),
            "跨租户访问或租户内权限异常",
        )


def evaluate_lab(lab):
    rows = lab["concurrent"]
    require(
        len(rows) == 20
        and {(r["session"], r["round"]) for r in rows}
        == {(i, n) for i in range(4) for n in range(5)}
        and all(
            r["http"] == 200
            and r["ms"] > 0
            and r["cents"] == (111000000 if r["session"] < 2 else 222000000)
            for r in rows
        )
        and lab["reload"]
        == dict(
            before=[111000000, 222000000], afterRevoke=403, displayedAfterRevoke=False
        ),
        "看板并发、权限隔离或撤销后重载异常",
    )
    check = lab["sourceChecks"]
    require(
        check["paused"] == check["renamedColumn"] == 422
        and check["publishPaused"] == check["publishStale"] == 409
        and check["foreignSource"] == 403
        and check["offline"] == 502
        and check["maskedCells"] == 40
        and check["reconnected"] is True
        and check["preserved"] == 6000000
        and check["restored"] == 111000000,
        "暂停、断连、脱敏或回退异常",
    )
    for file, key in [("lab_ledger.sql", "ledgerSha"), ("lab_control.sql", "sqlSha")]:
        require(
            sha256(
                Path(__file__).with_name(file).read_text(encoding="utf8").encode()
            ).hexdigest()
            == check[key],
            "独立核算 SQL 摘要不符",
        )
    reference = {
        "合计/previous": [2, 3000000, 0, 3000000, 0],
        "合计/current": [3, 9000000, 3000000, 6000000, 33.33],
        "华东/previous": [1, 2000000, 0, 2000000, 0],
        "华东/current": [2, 0, 3000000, -3000000, None],
        "华北/previous": [1, 1000000, 0, 1000000, 0],
        "华北/current": [1, 9000000, 0, 9000000, 0],
        "西南/previous": [0, None, None, None, None],
        "西南/current": [0, None, None, None, None],
    }
    columns = ["count", "paid", "refund", "net", "ratio"]
    require(
        check["sql"] == {k: dict(zip(columns, v)) for k, v in reference.items()}
        and check["app"]
        == {k: dict(zip(columns[1:], v[1:])) for k, v in reference.items()},
        "账本、SQL 与问数结果不一致",
    )


def evaluate_session(lab):
    require(
        lab.get("initialSources") == dict(http=200, source="lab-pg", object="ledger"),
        "无批次首次加载未取回已授权数据源",
    )
    board = lab.get("openBoard", {})
    require(
        board.get("cleared") is True
        and board.get("denied") == 403
        and board.get("retry") == board.get("reopened") == 200
        and board.get("cents") == 222000000,
        "已打开看板撤权或恢复授权复验失败",
    )


def verify(folder):
    def read(name):
        return json.loads((folder / (name + ".json")).read_text(encoding="utf8"))

    version = contract()
    checks = read("checks")
    deployment = read("deployment")
    require(
        checks["version"] == deployment["version"] == version
        and checks["result"] == "passed"
        and checks["jar"] == deployment["jar"]
        and deployment["status"] == "up",
        "构建、运行版本或摘要不匹配",
    )
    for file, field in [
        ("java", "javaTests"),
        ("regression", "pythonTests"),
        ("vitest", "frontendTests"),
        ("isolated-e2e", "e2e"),
    ]:
        require(junit(folder / (file + ".xml")) == checks[field], "测试数量不一致")
    junit(folder / "e2e.xml")
    for i in range(1, 7):
        for suffix in "ABC":
            case = f"{i:02d}" + suffix
            record = read(case)
            require(
                record["case"] == case
                and record["version"] == version
                and record["sha256"],
                "场景证据版本错误",
            )
            for name, digest in record["sha256"].items():
                path = (folder / name).resolve()
                require(
                    path.is_relative_to(folder.resolve())
                    and path.stat().st_size
                    and sha256(path.read_bytes()).hexdigest() == digest,
                    case + " 证据摘要错误",
                )
    edges = read("edge")
    require(
        edges["mismatchedTenant"] == edges["lockedAccount"] == 403
        and edges["model503"] == "unavailable"
        and edges["rule"]["current"] == -3000000
        and edges["ratio"]["current"] is None,
        "隔离边界复验失败",
    )
    require(
        read("control")["pg"] == read("control")["my"]
        and len(read("control")["pg"]) == 4,
        "数据源控制数不一致",
    )
    tenants = read("isolated-tenants")
    require(
        tenants["sameUser"]
        and tenants["sameDatabase"]
        and tenants["sameBatchLabel"]
        and tenants["totalsCents"] == [11100, 22200]
        and tenants["reopenedCents"] == 11100
        and tenants["bidirectional"]
        == dict(listed=False, render=409, resume=409, copy=409, followUp=409)
        and "isolated-tenants.json" in read("04A")["sha256"],
        "本地租户隔离验证失败",
    )
    require(junit(folder / "blind.xml") >= 4, "盲测工具检查缺失")
    evaluate_tenants(read("tenant-lab"), read("pilot-services"), checks["jar"], version)
    require(
        {
            "tenant-lab.json",
            "pilot-services.json",
            "tenant-0.png",
            "tenant-10.png",
        }.issubset(read("04A")["sha256"]),
        "缺少双租户现场证据",
    )
    evaluate_lab(read("tenant-lab"))
    for case in ("01C", "03A", "03B", "04C", "06C"):
        require(
            "tenant-lab.json" in read(case)["sha256"],
            case + " 缺少数据库与看板实测证据",
        )
    require("revoked-reload.png" in read("06C")["sha256"], "缺少撤权刷新截图")
    session = read("session-lab")
    evaluate_tenants(session, read("pilot-services"), checks["jar"], version)
    evaluate_lab(session)
    evaluate_session(session)
    for case, names in [
        ("01B", {"initial-sources.png"}),
        ("06C", {"revoked-open.png", "regranted.png", "session-reload.png"}),
    ]:
        require(
            (
                names
                | {
                    "session-lab.json",
                    "session-remote.sha256",
                    "session-e2e.xml",
                    "session-gate.json",
                }
            ).issubset(read(case)["sha256"]),
            case + " 缺少首屏加载或权限恢复现场证据",
        )
    gate = read("session-gate")
    require(
        junit(folder / "session-e2e.xml") == gate["e2e"]
        and gate["result"] == "passed"
        and gate["version"] == version
        and gate["deployedJar"] == checks["jar"]
        and gate["identicalFrontendFiles"] == 7,
        "本次页面构建和端到端记录不符",
    )
    board = read("portal-boards")
    require(
        board["partial"] == dict(listed=False, render=403, resume=403, selfReview=403)
        and board["east"]["batch"]
        and board["east"]["cents"] == [35000000, 45000000]
        and board["versions"]
        == dict(beforeApproval=403, afterWithdrawal=403, v2=[45000000, 35000000])
        and board["disabled"]["status"] in (401, 403)
        and board["disabled"]["returnedData"] is False
        and board["cleanup"],
        "跨组件授权、版本审批、撤回或停用账号验证失败",
    )
    for case, name in [
        ("06B", "combined.png"),
        ("06C", "portal-boards.json"),
        ("04A", "portal-boards.json"),
    ]:
        require(name in read(case)["sha256"], case + " 缺少组合看板证据")
    result = evaluate_model(read("holdout"))
    timing = read("pressure")
    require(
        timing["version"] == version and timing["jar"] == checks["jar"],
        "压测批次不匹配",
    )
    pressure = evaluate_pressure(timing)
    require(
        all(
            (r["modelMs"] > 0 if r["mode"] == "model" else r["modelMs"] == 0)
            for r in timing["records"]
        ),
        "调用路径与模型耗时不符",
    )
    print(
        "现场技术复验通过",
        version,
        result,
        pressure,
        "独立盲测和正式签收由阶段台账另行核验",
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    verify(parser.parse_args().folder)
