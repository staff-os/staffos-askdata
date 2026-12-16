"""仅为隔离的合成验收环境初始化一次。"""

import base64
import csv
import os
import secrets
import json
from pathlib import Path

root = Path(__file__).resolve().parent
os.chdir(root)
os.umask(0o077)
if Path(".env").exists():
    raise SystemExit("已有配置，禁止重复初始化")
keys = {
    x: secrets.token_hex(24)
    for x in [
        "META_PASSWORD",
        "PG_PASSWORD",
        "MY_PASSWORD",
        "ASK_PASSWORD",
        "PG_READ",
        "MY_READ",
    ]
}
Path(".env").write_text("".join(f"{k}={v}\n" for k, v in keys.items()))


def sqlfile(name, s):
    p = Path(name + ".sql")
    p.write_text(s, encoding="utf8")
    # 宿主机部署目录由 root 独占，容器中的数据库用户需要读取初始化文件。
    p.chmod(0o644)


sqlfile(
    "meta",
    f"""CREATE USER ask PASSWORD '{keys["ASK_PASSWORD"]}';
GRANT USAGE,CREATE ON SCHEMA public TO ask;""",
)
data = Path("../docs/source-example")
rows = list(
    csv.reader((data / "events.csv").read_text(encoding="utf-8-sig").splitlines())
)
for r in rows[1:]:
    r[0] = "0"
with open("sales.csv", "w", encoding="utf8", newline="") as f:
    csv.writer(f).writerows(rows)
checks = json.loads((data / "checks.json").read_text())
checks["tenant"] = 0
Path("checks.json").write_text(json.dumps(checks))
common = (
    """CREATE TABLE events(tenant bigint not null,event_id bigint primary key,day date,region varchar(16),channel varchar(16),kind varchar(8),cents bigint,state varchar(12));
INSERT INTO events VALUES """
    + ",".join(
        "(" + ",".join("'" + s.replace("'", "''") + "'" for s in row) + ")"
        for row in rows[1:]
    )
    + """;
CREATE VIEW sales_view AS SELECT * FROM events;
"""
)
sqlfile(
    "pg",
    common
    + f"""CREATE USER reader PASSWORD '{keys["PG_READ"]}';
GRANT SELECT ON sales_view TO reader;
ALTER ROLE reader SET default_transaction_read_only=on;""",
)
sqlfile(
    "my",
    "SET NAMES utf8mb4;\nUSE sales;\n"
    + common
    + f"""CREATE USER 'reader'@'%' IDENTIFIED BY '{keys["MY_READ"]}';
GRANT SELECT, SHOW VIEW ON sales.sales_view TO 'reader'@'%';""",
)
Path("config").mkdir()
path = Path("config/sources.json")
path.write_text(
    json.dumps(
        {
            name: dict(
                tenant=0,
                engine=engine,
                host=host,
                port=port,
                user="reader",
                password=keys[key],
                database="sales",
                schema=schema,
                objects=["sales_view"],
            )
            for name, engine, host, port, key, schema in [
                ("sales-pg", "postgres", "sales-pg", 5432, "PG_READ", "public"),
                ("sales-my", "mysql", "sales-my", 3306, "MY_READ", "sales"),
            ]
        }
    )
)
os.chown(path, 65534, 65534)
os.chown("config", 65534, 65534)
policy = Path("config/direct.json")
policy.write_text(
    json.dumps(
        dict(
            key=base64.b64encode(secrets.token_bytes(32)).decode(),
            targets=[
                dict(tenant=0, engine="postgres", host="sales-pg", port=5432),
                dict(tenant=0, engine="mysql", host="sales-my", port=3306),
            ],
        )
    ),
    encoding="utf8",
)
os.chown(policy, 65534, 65534)
