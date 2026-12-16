"""按单租户对账单生成全新的候选快照，禁止覆盖已发布文件。"""

import argparse
import csv
import json
import re
import sqlite3
from contextlib import closing
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
COLUMNS = "tenant,event_id,day,region,channel,kind,cents,state".split(",")
REGIONS = {"华东", "华北", "华南", "华中", "西北", "西南", "东北"}


def require(valid, detail):
    if not valid:
        raise ValueError(detail)


def number(text):
    require(
        re.fullmatch(r"[0-9]{1,19}", text) and int(text) <= 2**63 - 1,
        "编号与金额必须为 SQLite 范围内的非负整数",
    )
    return int(text)


def day(text):
    parsed = date.fromisoformat(text)
    require(parsed.isoformat() == text, "日期请用 YYYY-MM-DD")
    return parsed


def build(folder, output):
    check = json.loads((folder / "checks.json").read_text(encoding="utf-8-sig"))
    tenant, batch = check["tenant"], check["batch"]
    require(type(tenant) is int and 0 <= tenant < 2**63, "租户编号不正确")
    require(
        isinstance(batch, str) and re.fullmatch(r"[A-Za-z0-9_.-]{1,80}", batch),
        "批次编号不正确",
    )
    end = day(check["end_exclusive"])
    today = datetime.now(timezone(timedelta(hours=8))).date()
    require(end.weekday() == 0 and end <= today, "结束边界须为已到达的周一")
    start, mid = end - timedelta(days=14), end - timedelta(days=7)
    # 示例规模较小，内存中校验全部通过后才输出文件。
    with closing(sqlite3.connect(":memory:")) as db:
        db.executescript((HERE.parents[1] / "ledger.sql").read_text(encoding="utf8"))
        with (folder / "events.csv").open(encoding="utf-8-sig", newline="") as f:
            rows = csv.reader(f, strict=True)
            require(next(rows, None) == COLUMNS, "CSV 表头与模板不符")
            for line, row in enumerate(rows, 2):
                try:
                    t, event, posted, region, channel, kind, cents, state = row
                    require(number(t) == tenant, "租户不匹配")
                    require(start <= day(posted) < end, "日期超出两周窗口")
                    require(
                        region in REGIONS and channel in {"线上", "线下"},
                        "区域或渠道未知",
                    )
                    require(
                        kind in {"收", "退"} and state == "成功", "只接收成功收退事件"
                    )
                    db.execute(
                        "INSERT INTO ledger VALUES(?,?,?,?,?,?,?,?)",
                        (
                            tenant,
                            number(event),
                            posted,
                            region,
                            channel,
                            kind,
                            number(cents),
                            state,
                        ),
                    )
                except (ValueError, sqlite3.IntegrityError) as err:
                    raise ValueError(
                        f"第 {line} 条记录无效，请检查字段和重复事件。{err}"
                    ) from err
        for name, lower, upper in [("previous", start, mid), ("current", mid, end)]:
            counts = db.execute(
                """SELECT COUNT(*),
               COALESCE(SUM(CASE WHEN kind='收' THEN cents ELSE 0 END),0),
               COALESCE(SUM(CASE WHEN kind='退' THEN cents ELSE 0 END),0)
               FROM ledger WHERE day>=? AND day<?""",
                (lower.isoformat(), upper.isoformat()),
            ).fetchone()
            expected = check[name]
            require(
                isinstance(expected, dict)
                and all(type(v) is int for v in expected.values())
                and expected == dict(zip(("count", "paid", "refund"), counts)),
                f"{name} 记录数、实收或退款与源端对账单不符",
            )
            print(name, "行数", counts[0], "净额（分）", counts[1] - counts[2])
        db.execute(
            "INSERT INTO snapshot VALUES(?,?,?,?,1)",
            (tenant, batch, start.isoformat(), end.isoformat()),
        )
        db.commit()
        # 输出文件须为新的候选文件。归档和发布由操作人另行完成。
        data = db.serialize()
        with output.open("xb") as f:
            f.write(data)
    print("候选快照", output, "租户", tenant, "批次", batch)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "folder", type=Path, help="含 events.csv 和 checks.json 的源目录"
    )
    parser.add_argument("output", type=Path, help="不存在的候选数据库文件")
    args = parser.parse_args()
    try:
        build(args.folder, args.output)
    except (
        ValueError,
        KeyError,
        TypeError,
        OSError,
        sqlite3.Error,
        csv.Error,
        OverflowError,
    ) as exc:
        parser.error(str(exc))
