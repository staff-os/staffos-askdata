"""复现问数设计第 6 至 9 章的接入与异常样例。"""

import json
import runpy
import shutil
from datetime import date
from pathlib import Path

import httpx
import pytest
from fastapi.testclient import TestClient

import app

SOURCE = Path(__file__).resolve().parents[1] / "docs/source-example"
build = runpy.run_path(str(SOURCE / "build_snapshot.py"))["build"]


@pytest.mark.parametrize(
    ("old", "new"),
    [
        ("1,2,", "1,1,"),
        ("1,2,", "2,2,"),
        ("2026-11-30", "2026-11-29"),
        ("50000000", "51000000"),
        ("华东", "华西"),
        ("50000000", "-50000000"),
    ],
)
def test_bad_batch(tmp_path, old, new):
    shutil.copy(SOURCE / "checks.json", tmp_path)
    csv = (SOURCE / "events.csv").read_text(encoding="utf8")
    (tmp_path / "events.csv").write_text(csv.replace(old, new), encoding="utf8")
    output = tmp_path / "candidate.db"
    with pytest.raises(ValueError):
        build(tmp_path, output)
    assert not output.exists()


def test_no_overwrite(tmp_path):
    output = tmp_path / "existing.db"
    output.write_bytes(b"baseline")
    with pytest.raises(FileExistsError):
        build(SOURCE, output)
    assert output.read_bytes() == b"baseline"


def test_source_to_ask(tmp_path, monkeypatch):
    output = tmp_path / "ledger.db"
    build(SOURCE, output)
    policy = tmp_path / "policy.json"
    policy.write_text(
        json.dumps(
            {
                "1:7": {
                    "regions": ["华东", "华北"],
                    "metrics": ["net", "paid", "refund"],
                },
                "1:8": {"regions": ["华东"], "metrics": ["net"]},
            }
        ),
        encoding="utf8",
    )
    monkeypatch.setattr(app, "DEMO", False)
    monkeypatch.setattr(app, "latest_monday", lambda: date(2026, 12, 14))
    monkeypatch.setenv("ASK_LEDGER", str(output))
    monkeypatch.setenv("ASK_POLICY", str(policy))
    monkeypatch.setenv("ASK_GATEWAY", "http://mock")
    monkeypatch.delenv("ASK_MODEL_URL", raising=False)

    def me(url, **kw):
        user = int(kw["cookies"]["STAFFOS_SID"])
        data = {
            "user": {"tenantId": 1, "userId": user, "pwdMustChange": False},
            "products": [{"productKey": "askdata"}],
            "permissions": [
                "askdata:entry",
                "askdata:catalog:read",
                "askdata:query:run",
            ],
        }
        return httpx.Response(
            200, request=httpx.Request("GET", url), json={"code": 200, "data": data}
        )

    monkeypatch.setattr(app.httpx, "get", me)
    for user in ("7", "8"):
        with TestClient(
            app.app,
            cookies={"STAFFOS_SID": user},
            headers={
                "X-Platform-Tenant-Id": "1",
                "X-Platform-User-Id": user,
                "X-AskData": "1",
            },
        ) as c:
            a = c.post("/ask", json={"text": "上周净销售额按区域拆分"}).json()
            assert a["batch"] == "sales-20261214-r1"
            if user == "7":
                assert (a["total"]["previous"], a["total"]["current"]) == (
                    100000000,
                    80000000,
                )
                b = c.post("/ask", json={"text": "只看华东", "parent": a["id"]}).json()
                assert b["total"]["current"] == 35000000
                d = c.post("/ask", json={"text": "只看线上", "parent": b["id"]}).json()
                assert d["total"]["current"] == 25000000
            else:
                assert a["total"]["current"] == 35000000
                assert c.post("/ask", json={"text": "华北净额"}).status_code == 403
