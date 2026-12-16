import json
import sqlite3
from datetime import date

import httpx
import pytest
from fastapi.testclient import TestClient

import app
from example import sample


@pytest.fixture
def session(monkeypatch, tmp_path):
    monkeypatch.setattr(app, "DEMO", False)
    monkeypatch.setattr(app, "latest_monday", lambda: date(2026, 12, 14))
    policy = tmp_path / "policy.json"
    ledger = tmp_path / "ledger.db"
    rules = {
        "1:1": {"regions": ["华东", "华北"], "metrics": ["net", "paid", "refund"]},
        "1:2": {"regions": ["华东"], "metrics": ["net"]},
    }
    policy.write_text(json.dumps(rules), encoding="utf8")
    db = sqlite3.connect(ledger)
    src = sample()
    src.backup(db)
    src.close()
    db.close()
    monkeypatch.setenv("ASK_LEDGER", str(ledger))
    monkeypatch.setenv("ASK_POLICY", str(policy))
    monkeypatch.setenv("ASK_GATEWAY", "http://mock")
    monkeypatch.delenv("ASK_MODEL_URL", raising=False)
    actor = {"tenantId": 1, "userId": 1, "pwdMustChange": False, "enabled": True}
    context = {
        "user": actor,
        "products": [{"productKey": "askdata"}],
        "permissions": ["askdata:entry", "askdata:catalog:read", "askdata:query:run"],
    }

    def me(url, **args):
        assert url == "http://mock/auth/me" and args["cookies"] == {
            "STAFFOS_SID": "demo"
        }
        return httpx.Response(
            200, json={"code": 200, "data": context}, request=httpx.Request("GET", url)
        )

    monkeypatch.setattr(app.httpx, "get", me)
    with TestClient(
        app.app,
        cookies={"STAFFOS_SID": "demo"},
        headers={
            "x-askdata": "1",
            "X-Platform-User-Id": "1",
            "X-Platform-Tenant-Id": "1",
        },
    ) as client:
        yield client, context, ledger


def ask(c, text, parent=None):
    return c.post("/ask", json={"text": text, "parent": parent})


def test_two_periods(session):
    c, _, _ = session
    a = ask(c, "上周净销售额按区域拆分").json()
    assert a["total"]["current"] == 80000000 and a["total"]["growth"] == -20
    assert sum(r["delta"] for r in a["rows"]) == a["total"]["delta"] == -20000000
    b = ask(c, "只看华东", a["id"]).json()
    assert b["total"]["current"] == 35000000
    assert ask(c, "只看线上", b["id"]).json()["total"]["current"] == 25000000


@pytest.mark.parametrize(
    "q",
    [
        "上周销售额",
        "今年净额",
        "按客户查询净销售额",
        "上周净额和退款",
        "只看华东",
        "净额按区域和渠道拆分",
    ],
)
def test_clarify(session, q):
    assert ask(session[0], q).json()["status"] == "clarify"


def test_empty_and_zero(session):
    c, _, _ = session
    assert ask(c, "华北线上净额").json()["status"] == "empty"
    assert ask(c, "华北线下退款").json()["total"]["current"] == 0
    assert ask(c, "华北线下退款").json()["total"]["growth"] is None


def test_scope(session):
    c, ctx, _ = session
    old = ask(c, "净额").json()["id"]
    ctx["user"]["userId"] = 2
    assert c.get("/catalog").status_code == 403
    c.headers["X-Platform-User-Id"] = "2"
    assert ask(c, "只看线上", old).status_code == 409
    assert ask(c, "华北净额").status_code == 403
    assert ask(c, "实收").status_code == 403
    assert ask(c, "净额").json()["total"]["current"] == 35000000
    ctx["permissions"].remove("askdata:query:run")
    assert ask(c, "净额").status_code == 403
    ctx["products"] = []
    assert c.get("/catalog").status_code == 403


def test_revoke(session, monkeypatch):
    c, ctx, _ = session
    original = app.compute

    def compute(*a):
        result = original(*a)
        ctx["user"]["locked"] = True
        return result

    monkeypatch.setattr(app, "compute", compute)
    assert ask(c, "净额").status_code == 403


def test_batch(session):
    c, _, dbfile = session
    parent = ask(c, "净额").json()["id"]
    with sqlite3.connect(dbfile) as db:
        db.execute("UPDATE snapshot SET batch='next'")
    assert ask(c, "只看华东", parent).status_code == 409
    with sqlite3.connect(dbfile) as db:
        db.execute("UPDATE snapshot SET complete=0")
    assert ask(c, "净额").status_code == 409
    db.close()


def test_stale(session, monkeypatch):
    monkeypatch.setattr(app, "latest_monday", lambda: date(2026, 12, 21))
    assert ask(session[0], "上周净额").status_code == 409
    assert ask(session[0], "最近完整周净额").status_code == 200


def test_invalid_session_and_payload(session):
    c, _, _ = session
    assert c.post("/ask", json={"text": "净额", "tenant": 1}).status_code == 422
    assert (
        c.post(
            "/ask", json={"text": "净额"}, headers={"Sec-Fetch-Site": "cross-site"}
        ).status_code
        == 403
    )
    c.cookies.clear()
    assert c.get("/catalog").status_code == 401


def test_optional_model(session, monkeypatch):
    c, _, _ = session
    monkeypatch.setenv("ASK_MODEL_URL", "http://mock/model")
    monkeypatch.setenv("ASK_MODEL", "model")
    intent = {"metric": "net", "region": "华东", "channel": None, "group": "total"}

    def response(url, **kw):
        assert "STAFFOS_SID" not in str(kw)
        return httpx.Response(
            200,
            request=httpx.Request("POST", url),
            json={"choices": [{"message": {"content": json.dumps(intent)}}]},
        )

    monkeypatch.setattr(app.httpx, "post", response)
    assert ask(c, "帮我看看华东净额").json()["total"]["current"] == 35000000
    intent["region"] = "华南"
    assert ask(c, "帮我看看净额").status_code == 403
    intent["sql"] = "无效字段"
    assert ask(c, "帮我看看净额").json()["status"] == "clarify"
