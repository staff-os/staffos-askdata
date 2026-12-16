"""固定两周的合成样本，单位为分。仅供本机演示和自动测试。"""

import sqlite3
from pathlib import Path


def sample():
    db = sqlite3.connect(":memory:")
    db.executescript(Path(__file__).with_name("ledger.sql").read_text(encoding="utf8"))
    values = [
        ("2026-11-30", "华东", "线上", "收", 50),
        ("2026-12-01", "华东", "线上", "退", 5),
        ("2026-12-02", "华东", "线下", "收", 15),
        ("2026-12-03", "华北", "线下", "收", 40),
        ("2026-12-07", "华东", "线上", "收", 35),
        ("2026-12-08", "华东", "线下", "收", 10),
        ("2026-12-09", "华东", "线上", "退", 10),
        ("2026-12-13", "华北", "线下", "收", 45),
    ]
    for i, (day, region, channel, kind, amount) in enumerate(values):
        db.execute(
            "INSERT INTO ledger VALUES(1,?,?,?,?,?,?, '成功')",
            (i, day, region, channel, kind, amount * 1_000_000),
        )
    db.execute(
        "INSERT INTO ledger VALUES(1,88,'2026-12-12','华东','线上','收',90000000,'撤销')"
    )
    db.execute(
        "INSERT INTO ledger VALUES(2,89,'2026-12-12','华东','线上','收',99000000,'成功')"
    )
    db.execute("INSERT INTO snapshot VALUES(1,'demo-1214','2026-11-30','2026-12-14',1)")
    db.commit()
    return db
