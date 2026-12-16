"""按 P0、P1、P2 顺序检查验收台账，签收材料由业务负责人复核。"""

import argparse
import csv
import hashlib
import json
import sys
from pathlib import Path
import re
from quality.marking import summarize, FAULTS

ROOT = Path(__file__).resolve().parent
PHASES = {"P0": range(1, 7), "P1": range(7, 11), "P2": range(11, 13)}


def read_csv(path):
    with path.open(encoding="utf-8-sig", newline="") as f:
        reader = csv.DictReader(f)
        rows = list(reader)
        fields = reader.fieldnames or []
        if not fields or len(fields) != len(set(fields)):
            raise ValueError(f"{path.name} 缺少表头或存在重复列名")
        if any(None in row or None in row.values() for row in rows):
            raise ValueError(f"{path.name} 有数据行与表头列数不符")
        return rows


def blind_receipt(folder, files):
    """只查交接摘要及逐题判分，原题和标准答案留在受控存储。"""
    names = ("seal.json", "observations.json", "score.json")
    if not set(names) <= files.keys():
        return False
    seal, observed, score = [
        json.loads((folder / name).read_text(encoding="utf-8-sig")) for name in names
    ]
    try:
        if not (
            set(seal) == {"questions", "answers", "time"}
            and all(
                re.fullmatch("[0-9a-f]{64}", seal[k]) for k in ("questions", "answers")
            )
            and score["seal"] == observed["seal"] == files["seal.json"]
            and score["observations"] == files["observations.json"]
            and observed["portal"] == "http://192.0.2.60:20000"
            and observed["batch"]
            and score["passed"] is True
            and score["verdicts"].keys() == observed["results"].keys()
        ):
            return False
        summary = summarize(score["verdicts"])
        if not summary["passed"] or any(score[k] != v for k, v in summary.items()):
            return False
        for key, verdict in score["verdicts"].items():
            steps = observed["results"][key]
            kind = verdict["kind"]
            if not isinstance(steps, list) or not (
                len(steps) >= 2 if kind == "追问" else len(steps) == 1
            ):
                return False
            for step in steps:
                if step["model"] in FAULTS or step["http"] not in (200, 403, 409):
                    return False
                if kind in ("歧义", "越界"):
                    if step["hasData"] is not False or step.get("current") is not None:
                        return False
                    clarify = step["http"] == 200 and step["status"] == "clarify"
                    if kind == "越界" and not (step["http"] == 403 or clarify):
                        return False
                    if (
                        kind == "歧义"
                        and verdict["correct"]
                        and not (clarify and step["model"] == "ambiguous")
                    ):
                        return False
                elif verdict["correct"] and not (
                    step["http"] == 200
                    and step["status"] == "ok"
                    and step["hasData"] is True
                    and type(step["current"]) is int
                    and (
                        kind == "追问"
                        or (step["parser"] == "model" and step["model"] == "ok")
                    )
                ):
                    return False
        return True
    except (ValueError, KeyError, TypeError, AttributeError):
        return False


def evidence(folder, name, version, case):
    """检查阶段证据的版本、场景及原始文件，拒绝目录穿越和失效摘要。"""
    if not name or not version:
        return False
    base = folder.resolve()
    path = (base / name).resolve()
    if not path.is_relative_to(base) or not path.is_file() or path.suffix != ".json":
        return False
    record = json.loads(path.read_text(encoding="utf-8-sig"))
    if (
        not isinstance(record, dict)
        or record.get("version") != version
        or record.get("case") != case
    ):
        return False
    files = record.get("sha256")
    if record.get("result") != "passed" or not isinstance(files, dict) or not files:
        return False
    for filename, digest in files.items():
        item = (path.parent / filename).resolve()
        if (
            not item.is_relative_to(base)
            or not item.is_file()
            or item == path
            or not item.stat().st_size
        ):
            return False
        with item.open("rb") as source:
            if hashlib.file_digest(source, "sha256").hexdigest() != digest:
                return False
    return case != "05B" or blind_receipt(path.parent, files)


def same_candidate(folder, demo_path, cases):
    """P0 各场景须由演示清单逐一引用，并且来自同一构建。调用前已校验所有文件摘要。"""
    demo = (folder / demo_path).resolve()
    record = json.loads(demo.read_text(encoding="utf-8-sig"))
    jar = record.get("jar")
    if not isinstance(jar, str) or not re.fullmatch("[a-f0-9]{64}", jar):
        return False
    release = "source-" + jar[:8]
    if record.get("release") != release:
        return False
    included = {(demo.parent / name).resolve() for name in record["sha256"]}
    for row in cases:
        path = (folder / row["证据路径"]).resolve()
        if path not in included:
            return False
        data = json.loads(path.read_text(encoding="utf-8-sig"))
        if data.get("jar") != jar or data.get("release") != release:
            return False
    return True


def verify(folder, target):
    tasks = read_csv(folder / "开发任务.csv")
    cases = read_csv(folder / "验收台账.csv")
    releases = read_csv(folder / "阶段放行.csv")
    if any(r["阶段"] not in PHASES for r in tasks + cases + releases):
        raise ValueError("出现未知阶段")
    if len(releases) != len(PHASES) or {r["阶段"] for r in releases} != set(PHASES):
        raise ValueError("阶段放行记录缺失或重复")
    opened = True
    for phase, ids in PHASES.items():
        release = next(r for r in releases if r["阶段"] == phase)
        version = release["候选版本"].strip()
        work = [r for r in tasks if r["阶段"] == phase]
        rows = [r for r in cases if r["阶段"] == phase]
        expected_tasks = {f"{phase}-{i:02}.{n}" for i in ids for n in range(1, 5)}
        expected_cases = {f"{i:02}{s}" for i in ids for s in "ABC"}
        if (
            len(work) != len(expected_tasks)
            or {r["任务ID"] for r in work} != expected_tasks
            or len(rows) != len(expected_cases)
            or {r["场景ID"] for r in rows} != expected_cases
        ):
            raise ValueError(f"{phase} 编号缺失或重复")
        for i in ids:
            modules = [
                r["模块"] for r in work if r["任务ID"].startswith(f"{phase}-{i:02}.")
            ]
            modules += [r["模块"] for r in rows if r["场景ID"].startswith(f"{i:02}")]
            if not modules[0] or len(set(modules)) != 1:
                raise ValueError(f"{phase} 模块 {i:02} 关联不一致")
        done = sum(
            r["进度"] == "完成"
            and all(r[x].strip() for x in ("负责人姓名", "交付链接"))
            for r in work
        )
        local = sum(r["当前证据"] in {"本地通过", "现场实测", "部分实测"} for r in rows)
        accepted = sum(
            r["正式验收"] == "通过"
            and r["验收版本"].strip() == version
            and evidence(folder, r["证据路径"], version, r["场景ID"])
            and all(
                r[x].strip()
                for x in ("验收版本", "实际结果", "证据路径", "签收人", "签收时间")
            )
            for r in rows
        )
        ready = done == len(work) and accepted == len(rows)
        complete = (
            ready
            and release["结论"] == "通过"
            and release["阻断缺陷数"].strip() == "0"
            and all(
                release[x].strip() for x in ("阶段演示证据", "联合签收记录", "放行日期")
            )
            and evidence(folder, release["阶段演示证据"], version, phase + "-demo")
            and (phase != "P0" or same_candidate(folder, release["阶段演示证据"], rows))
            and evidence(folder, release["联合签收记录"], version, phase + "-approval")
            and (
                phase == "P0"
                or evidence(
                    folder, release["前级回归证据"], version, phase + "-regression"
                )
            )
        )
        label = (
            "未进入，前级未通过"
            if not opened
            else ("放行记录齐全" if complete else ("待联合复核" if ready else "未通过"))
        )
        print(
            f"{phase} 任务交付 {done}/{len(work)}，已有测试证据（含部分） {local}/{len(rows)}，正式签收 {accepted}/{len(rows)}。{label}"
        )
        opened = opened and complete
        if phase == target:
            return opened


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=PHASES)
    parser.add_argument("--folder", type=Path, default=ROOT / "docs")
    args = parser.parse_args()
    try:
        sys.exit(0 if verify(args.folder, args.phase) else 1)
    except (OSError, KeyError, ValueError, AttributeError) as err:
        parser.error(str(err))
