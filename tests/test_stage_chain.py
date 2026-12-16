"""阶段验收仅在临时目录演练，绝不写入正式台账。"""

import csv
import hashlib
import json
from pathlib import Path
import pytest
from verify_stage import read_csv, verify, evidence as verify_file
from quality import blind


def test_full_chain(tmp_path, blind_fixture):
    folder = Path(__file__).resolve().parents[1] / "docs"
    tasks, cases, stages = [
        read_csv(folder / f"{n}.csv") for n in ["开发任务", "验收台账", "阶段放行"]
    ]

    def write():
        for name, rows in zip(
            ["开发任务", "验收台账", "阶段放行"], [tasks, cases, stages]
        ):
            with (tmp_path / f"{name}.csv").open(
                "w", encoding="utf-8-sig", newline=""
            ) as f:
                w = csv.DictWriter(f, fieldnames=rows[0].keys())
                w.writeheader()
                w.writerows(rows)

    (tmp_path / "data.txt").write_text("fixture", encoding="utf8")

    build = dict(jar="a" * 64, release="source-aaaaaaaa")

    def evidence(case):
        file = case + ".json"
        (tmp_path / file).write_text(
            json.dumps(
                dict(
                    **build,
                    case=case,
                    result="passed",
                    version="fixture",
                    sha256={"data.txt": hashlib.sha256(b"fixture").hexdigest()},
                )
            )
        )
        return file

    # 临时目录内演练。仅打勾或附普通回归证据不能通过 05B。
    def put(name, data):
        file = tmp_path / name
        file.write_text(json.dumps(data), encoding="utf8")
        return blind.read(file)[1]

    rows, answers, actual = blind_fixture
    files = {}
    files["seal.json"] = put(
        "seal.json", dict(questions="a" * 64, answers="b" * 64, time="fixture")
    )
    observation = dict(
        seal=files["seal.json"],
        results=actual,
        portal="http://192.0.2.60:20000",
        batch="fixture",
    )
    files["observations.json"] = put("observations.json", observation)
    report = dict(
        seal=files["seal.json"],
        observations=files["observations.json"],
        **blind.score(rows, answers, actual),
    )

    def publish():
        files["score.json"] = put("score.json", report)
        put(
            "05B.json",
            dict(**build, case="05B", result="passed", version="fixture", sha256=files),
        )

    for r in tasks:
        r.update(进度="完成", 负责人姓名="fixture", 交付链接="data.txt")
    for r in cases:
        r.update(
            正式验收="通过",
            验收版本="fixture",
            证据路径=evidence(r["场景ID"]),
            实际结果="fixture",
            签收人="fixture",
            签收时间="2026-12-14",
        )
    for r in stages:
        phase = r["阶段"]
        r.update(
            候选版本="fixture",
            阶段演示证据=evidence(phase + "-demo"),
            联合签收记录=evidence(phase + "-approval"),
            前级回归证据=evidence(phase + "-regression"),
            阻断缺陷数="0",
            放行日期="2026-12-14",
            结论="通过",
        )
    write()
    assert not verify(tmp_path, "P0")
    publish()

    def index():
        items = {
            r["证据路径"]: blind.read(tmp_path / r["证据路径"])[1]
            for r in cases
            if r["阶段"] == "P0"
        }
        put(
            "P0-demo.json",
            dict(
                **build,
                case="P0-demo",
                version="fixture",
                result="passed",
                sha256=items,
            ),
        )

    # 仅版本号相同不足以放行。演示必须覆盖全部场景，且摘要重算后仍要查制品。
    assert not verify(tmp_path, "P0")
    index()
    assert verify(tmp_path, "P2")
    original = blind.read(tmp_path / "01A.json")[0]
    for bad in [dict(jar="a" * 8 + "b" * 56), dict(release="source-bbbbbbbb")]:
        put("01A.json", {**original, **bad})
        index()
        assert not verify(tmp_path, "P0")
    put("01A.json", original)
    index()
    assert verify(tmp_path, "P2")
    for field, bad in [("observations", "f" * 64), ("passed", False), ("correct", {})]:
        old = report[field]
        report[field] = bad
        publish()
        assert not verify_file(tmp_path, "05B.json", "fixture", "05B")
        report[field] = old
    report["verdicts"]["x0"]["wrongAmount"] = True
    publish()
    assert not verify(tmp_path, "P0")
    report["verdicts"]["x0"]["wrongAmount"] = False
    publish()
    assert verify(tmp_path, "P2")
    for row, key, bad in [
        (tasks[0], "交付链接", ""),
        (cases[0], "签收人", ""),
        (cases[0], "验收版本", "wrong"),
        (cases[0], "证据路径", "02A.json"),
        (stages[0], "结论", "未通过"),
        (stages[1], "前级回归证据", ""),
        (stages[2], "阻断缺陷数", "1"),
    ]:
        old = row[key]
        row[key] = bad
        write()
        assert not verify(tmp_path, "P2")
        row[key] = old
    write()
    (tmp_path / "data.txt").write_text("modified")
    assert not verify(tmp_path, "P0")
    cases.append(cases[0])
    write()
    with pytest.raises(ValueError):
        verify(tmp_path, "P2")
