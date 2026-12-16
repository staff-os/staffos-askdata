"""同一 JAR、同一临时元数据库、同号用户的租户隔离测试。仅模拟门户。"""

import json
import os
import subprocess
import tempfile
import threading
import time
from contextlib import contextmanager
from http.server import ThreadingHTTPServer
from pathlib import Path

import httpx
from local_gateway import root, origin, config
from local_gateway import Gateway as Fixture


@contextmanager
def server(tenant, directory):
    Fixture.tenant = Fixture.platform_tenant = tenant
    db = (directory / "local").as_posix()
    process = subprocess.Popen(
        [
            "java",
            "-jar",
            str(root / "target/staffos-askdata.jar"),
            "--server.address=127.0.0.1",
            "--server.port=21331",
            "--spring.datasource.url=jdbc:h2:file:"
            + db
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;WRITE_DELAY=0",
            "--spring.datasource.username=sa",
            "--ask.gateway=" + origin,
            "--ask.origin=" + origin,
            f"--ask.steward={tenant}:2001",
            "--ask.connections=" + str(config),
        ],
        cwd=directory,
        env={
            k: v
            for k, v in os.environ.items()
            if not k.upper().startswith(("ASK_", "SPRING_"))
        },
    )
    try:
        with httpx.Client(
            base_url=origin,
            headers={"Origin": origin, "X-Askdata": "1"},
            trust_env=False,
            timeout=12,
        ) as client:
            for _ in range(80):
                assert process.poll() is None
                if client.get("/healthz").status_code == 200:
                    break
                time.sleep(0.3)
            else:
                raise RuntimeError("本地服务未就绪")

            def request(path, status=200, **body):
                result = client.request(
                    "POST" if body else "GET", "/api/askdata/" + path, json=body or None
                )
                assert result.status_code == status, (path, result.status_code)
                value = result.json()
                if status != 200:
                    assert not set(value).intersection(
                        {"rows", "total", "batch", "widgets", "plan", "version"}
                    )
                return value

            yield request
    finally:
        process.terminate()
        process.wait(timeout=12)


def publish(api, tenant, cents):
    source = api(
        "sources",
        action="save",
        ref="csv",
        name="同名连接",
        paused=False,
        intervalMinutes=0,
    )
    csv = f"""tenant,event_id,day,region,channel,kind,cents,state
{tenant},1,2026-12-01,华东,线上,收,100,成功
{tenant},2,2026-12-08,华东,线上,收,{cents},成功
"""
    snap = api(
        "datasets/validate",
        source=source["id"],
        file=csv,
        batch="same-id",
        mapping={},
        control=dict(
            end="2026-12-14",
            previous=dict(count=1, paid=100, refund=0),
            current=dict(count=1, paid=cents, refund=0),
        ),
    )
    api("datasets/publish", id=snap["id"], rollback=False)
    answer = api("ask", text="净额按区域", mode="rule")
    assert answer["total"]["current"] == cents
    board = api("boards", parent=answer["id"], title="同名看板", chart="table")
    return board["id"], answer["id"]


def cross(api, other):
    board, parent = other
    assert all(x["id"] != board for x in api("boards"))
    api("boards/render", 409, id=board)
    api("boards/render", 409, id=board, resume=True)
    api(
        "boards",
        409,
        title="跨租户复用",
        widgets=[dict(board=board, index=0, chart="line")],
    )
    api("ask", 409, text="只看华东", parent=parent)


def main():
    if not __debug__:
        raise RuntimeError("禁止关闭断言")
    gateway = ThreadingHTTPServer(("127.0.0.1", 21332), Fixture)
    threading.Thread(target=gateway.serve_forever, daemon=True).start()
    try:
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            with server(0, directory) as first:
                left = publish(first, 0, 11100)
            with server(10, directory) as second:
                assert not second("boards")
                right = publish(second, 10, 22200)
                cross(second, left)
            with server(0, directory) as first:
                assert first("boards/render", id=left[0])["total"]["current"] == 11100
                cross(first, right)
    finally:
        gateway.shutdown()
        gateway.server_close()
    report = dict(
        mode="isolated H2 and mock StaffOS",
        tenants=[0, 10],
        sameUser=True,
        sameDatabase=True,
        sameBatchLabel=True,
        totalsCents=[11100, 22200],
        reopenedCents=11100,
        bidirectional=dict(
            listed=False, render=409, resume=409, copy=409, followUp=409
        ),
    )
    (root / "target/isolated-tenants.json").write_text(
        json.dumps(report, indent=2), encoding="utf8"
    )
    print(report)


if __name__ == "__main__":
    main()
