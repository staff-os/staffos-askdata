"""P0 测试站点有节奏的 20 用户实测。通过真实登录获取各自的会话，不落盘。"""

import json
import os
from contextlib import ExitStack
from datetime import datetime, timezone
from pathlib import Path
import statistics
import time
from concurrent.futures import ThreadPoolExecutor
import threading
import httpx

api = "/api/askdata/"

USERS = 20
SECONDS = 1800
INTERVAL = 12


def clock():
    return datetime.now(timezone.utc).isoformat()


def request(client, mode):
    start = time.perf_counter()
    result = {"mode": mode, "ok": False, "timeout": False}
    try:
        res = client.post(
            api + "ask", json={"text": "最近完整周净销售额按区域拆分", "mode": mode}
        )
        value = res.json()
        result.update(
            http=res.status_code,
            status=value.get("modelStatus"),
            modelMs=value.get("modelMs"),
        )
        result["timeout"] = result["status"] == "timeout"
        result["ok"] = (
            res.status_code == 200
            and value.get("parser") == mode
            and value.get("total", {}).get("current") == 80000000
            and value.get("plan", {}).get("group") == "region"
        )
    except (ValueError, httpx.HTTPError) as exc:
        result.update(
            status=type(exc).__name__, timeout=isinstance(exc, httpx.TimeoutException)
        )
    result["ms"] = round((time.perf_counter() - start) * 1000, 2)
    return result


def wait_until(deadline):
    """使用同一高精度时钟安排并记录采样。若系统提前唤醒，继续等到计划时刻。"""
    while True:
        now = time.perf_counter()
        if now >= deadline:
            return now
        time.sleep(deadline - now)


def run(i, client, barrier):
    barrier.wait(timeout=30)
    start = time.perf_counter()
    records = []
    for n in range(SECONDS // INTERVAL):
        sample = wait_until(start + n * INTERVAL)
        mode = "model" if (n + i) % 2 else "rule"
        row = dict(
            offsetMs=round((sample - start) * 1000, 2),
            **request(client, mode),
        )
        records.append(dict(user=i, round=n, **row))
        if i == 0 and n % 5 == 0:
            print(n, clock(), row, flush=True)
        if n >= 3 and not any(r["ok"] for r in records[-4:]):
            raise RuntimeError("连续四次失败，停止该用户的请求")
    wait_until(start + SECONDS)
    return records


def stats(rows):
    values = [r["ms"] for r in rows]
    failures = sum(not r["ok"] for r in rows)
    return dict(
        requests=len(rows),
        failures=failures,
        failureRate=failures / len(rows),
        timeouts=sum(r["timeout"] for r in rows),
        p95ms=sorted(values)[(95 * len(values) + 99) // 100 - 1],
        medianMs=statistics.median(values),
        maxMs=max(values),
    )


def measure(clients):
    assert len(clients) == USERS and all(c.cookies.get("STAFFOS_SID") for c in clients)
    assert len({client.cookies.get("STAFFOS_SID") for client in clients}) == USERS
    warm = [request(clients[0], mode) for mode in ["rule", "model"]]
    assert all(x["ok"] for x in warm), warm
    started_build = Path("target/checks.json").read_bytes()
    start = clock()
    barrier = threading.Barrier(USERS)
    with ThreadPoolExecutor(max_workers=USERS) as pool:
        futures = [pool.submit(run, i, c, barrier) for i, c in enumerate(clients)]
        rows = [row for f in futures for row in f.result()]
    end = clock()
    assert started_build == Path("target/checks.json").read_bytes()
    summary = {
        mode: stats([r for r in rows if r["mode"] == mode])
        for mode in ["rule", "model"]
    }
    report = dict(
        version=json.loads(started_build)["version"],
        jar=json.loads(started_build)["jar"],
        start=start,
        end=end,
        users=USERS,
        duration=SECONDS,
        interval=INTERVAL,
        warmup=warm,
        summary=summary,
        records=rows,
    )
    return report


def main():
    from playwright.sync_api import sync_playwright
    from portal_scope import call, login, origin
    from portal_semantics import member

    with sync_playwright() as pl, ExitStack() as cleanup:
        b = pl.chromium.launch(channel=os.getenv("ASK_BROWSER"), headless=True)
        cleanup.callback(b.close)
        admin = login(b, os.environ["ASK_E2E_USER"], os.environ["ASK_E2E_PASSWORD"])
        assert call(admin, api + "catalog")["model"]
        clients = []
        for i in range(USERS):
            page, _ = member(
                b, admin, cleanup, "reader", ["net", "paid", "refund"], minutes=60
            )
            session = cleanup.enter_context(
                httpx.Client(
                    base_url=origin,
                    headers={"Origin": origin, "X-Askdata": "1"},
                    cookies={
                        c["name"]: c["value"]
                        for c in page.context.cookies(origin)
                        if c["name"] == "STAFFOS_SID"
                    },
                    timeout=13,
                    trust_env=False,
                )
            )
            assert session.get(api + "catalog").status_code == 200
            page.context.close()
            clients.append(session)
            print("ready", i + 1, flush=True)
        report = measure(clients)
    report["cleanup"] = True
    summary = report["summary"]
    Path("target/pressure.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf8"
    )
    print(summary)
    if (
        summary["rule"]["p95ms"] > 2000
        or summary["model"]["p95ms"] > 8000
        or any(s["failures"] for s in summary.values())
    ):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
