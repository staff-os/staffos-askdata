"""智能问数服务。默认使用 StaffOS，演示必须显式启用。"""

import json
import os
import re
import secrets
import sqlite3
import time
from contextlib import closing
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from threading import Lock
from typing import Literal

import httpx
from fastapi import FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel, ConfigDict, Field

ROOT = Path(__file__).parent
DEMO = os.getenv("ASK_MODE") == "demo"
METRICS = {
    "net": ("净销售额", "实收 − 退款"),
    "paid": ("实收金额", "成功收款之和"),
    "refund": ("退款金额", "成功退款之和"),
}
GROUPS = {"region": "区域", "channel": "渠道", "total": "合计"}
REGIONS = ("华东", "华北", "华南", "华中", "西北", "西南", "东北")
app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
history = {}
lock = Lock()


def fail(status, message):
    raise HTTPException(status, message)


@app.exception_handler(RequestValidationError)
async def invalid(request, exc):
    return JSONResponse({"detail": "请求字段或格式不正确。"}, 422)


@app.middleware("http")
async def protect(request, call_next):
    if request.method == "POST" and (
        request.headers.get("x-askdata") != "1"
        or request.headers.get("sec-fetch-site", "same-origin") != "same-origin"
    ):
        return JSONResponse({"detail": "仅接受同源问数。"}, 403)
    response = await call_next(request)
    response.headers["Cache-Control"] = "no-store"
    return response


def principal(request, query=False):
    if DEMO:
        return 1, 1, ("华东", "华北"), tuple(METRICS)
    sid = request.cookies.get("STAFFOS_SID")
    if not sid:
        fail(401, "请从 StaffOS 登录。")
    try:
        r = httpx.get(
            os.environ["ASK_GATEWAY"].rstrip("/") + "/auth/me",
            cookies={"STAFFOS_SID": sid},
            timeout=3,
            trust_env=False,
        )
        if r.status_code in (401, 403):
            fail(401, "会话已失效。")
        r.raise_for_status()
        payload = r.json()
        data = payload["data"]
        u = data["user"]
        tenant, uid = u["tenantId"], u["userId"]
        if (
            payload["code"] != 200
            or u.get("enabled", True) is not True
            or u.get("locked", False) is not False
            or u["pwdMustChange"] is not False
        ):
            fail(403, "当前账号不可用。")
        if u.get("accountExpireAt") is not None and datetime.fromisoformat(
            u["accountExpireAt"]
        ) <= datetime.now(timezone.utc):
            fail(403, "账号已过期。")
        for key, val in (("Tenant", tenant), ("User", uid)):
            if (
                type(val) is not int
                or val < 0
                or request.headers.get(f"X-Platform-{key}-Id") != str(val)
            ):
                fail(403, "用户上下文不一致。")
        codes = {"askdata:entry", "askdata:catalog:read"}
        if query:
            codes.add("askdata:query:run")
        if not any(
            x["productKey"] == "askdata" for x in data["products"]
        ) or not codes.issubset(data["permissions"]):
            fail(403, "缺少问数许可。")
        policy = json.loads(Path(os.environ["ASK_POLICY"]).read_text(encoding="utf8"))
        rule = policy.get(f"{tenant}:{uid}", {})
        regions, metrics = rule.get("regions"), rule.get("metrics")
        if (
            not all(isinstance(x, list) and x for x in (regions, metrics))
            or not set(regions) <= set(REGIONS)
            or not set(metrics) <= METRICS.keys()
        ):
            fail(403, "尚未配置有效的数据范围。")
        return tenant, uid, tuple(sorted(set(regions))), tuple(sorted(set(metrics)))
    except (httpx.HTTPError, OSError, KeyError, ValueError, AttributeError, TypeError):
        fail(503, "身份或数据策略暂时无法验证。")


class Question(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)
    text: str = Field(min_length=1, max_length=180)
    parent: str | None = Field(default=None, max_length=64)


class Intent(BaseModel):
    model_config = ConfigDict(extra="forbid")
    metric: Literal["net", "paid", "refund"]
    group: Literal["region", "channel", "total"]
    region: str | None
    channel: Literal["线上", "线下"] | None


def model(text, prior, actor):
    # 只发送候选口径和当前条件，禁止下发会话、业务流水和查询结果。
    prompt = {
        "question": text,
        "prior": prior,
        "regions": actor[2],
        "metrics": {k: METRICS[k][0] for k in actor[3]},
        "schema": Intent.model_json_schema(),
    }
    try:
        headers = {}
        if os.getenv("ASK_MODEL_KEY"):
            headers["Authorization"] = "Bearer " + os.environ["ASK_MODEL_KEY"]
        r = httpx.post(
            os.environ["ASK_MODEL_URL"],
            headers=headers,
            timeout=10,
            trust_env=False,
            json={
                "model": os.environ["ASK_MODEL"],
                "temperature": 0,
                "max_tokens": 180,
                "messages": [
                    {
                        "role": "system",
                        "content": "只解析最近完整周对比前一周的销售查询。返回符合schema的JSON。沿用未改变的条件。歧义、无权、未知筛选、其他时间均返回{}。禁止SQL。",
                    },
                    {"role": "user", "content": json.dumps(prompt, ensure_ascii=False)},
                ],
            },
        )
        r.raise_for_status()
        return Intent.model_validate_json(r.json()["choices"][0]["message"]["content"])
    except (httpx.HTTPError, KeyError, ValueError, TypeError, IndexError):
        return None


def interpret(text, prior, actor):
    if re.search(
        r"月|年|季度|昨天|今天|明天|本周|上上周|去年|上季度|上两周|这周|日|[0-9]|前周|预测|原因|为什么|客户|明细|利润|平均|占比|转化|排名|订单|导出|不看|排除|不要|除了|任意|全公司|全部区域",
        text,
    ):
        return None
    allowed = {
        "net": "净销售额|销售净额|净额",
        "paid": "实收金额|实收|收款金额",
        "refund": "退款金额|退款",
    }
    metrics = [k for k, pat in allowed.items() if re.search(pat, text)]
    regions = [r for r in REGIONS if r in text]
    channels = [c for c in ("线上", "线下") if c in text]
    groups = [g for g, label in GROUPS.items() if label in text]
    if len(metrics) > 1 or max(map(len, (regions, channels, groups))) > 1:
        return None
    if any(r not in actor[2] for r in regions) or any(
        k not in actor[3] for k in metrics
    ):
        fail(403, "该指标或范围不可查询。")
    if "销售额" in text and not metrics:
        return None
    remain = re.sub(
        "|".join(
            [
                *allowed.values(),
                *REGIONS,
                "线上|线下|区域|渠道|合计",
                r"上周|最近完整周|按|分组|拆分|对比|前一周|环比|变化|上升|下降|涨跌|改为|只看|查看|看|是多少|多少|比较|情况|的|如何|呢|请|查一下|统计|[，。？,?！\s]",
            ]
        ),
        "",
        text,
    )
    if remain:
        return model(text, prior, actor) if os.getenv("ASK_MODEL_URL") else None
    if not any([metrics, regions, channels, groups]) or (not metrics and not prior):
        return None
    p = dict(prior or {"group": "total", "region": None, "channel": None})
    for name, items in [
        ("metric", metrics),
        ("group", groups),
        ("region", regions),
        ("channel", channels),
    ]:
        if items:
            p[name] = items[0]
    return Intent(**p)


def open_db():
    if DEMO:
        from example import sample

        return sample()
    return sqlite3.connect(
        Path(os.environ["ASK_LEDGER"]).resolve().as_uri() + "?mode=ro",
        uri=True,
        timeout=2,
    )


def latest_monday():
    today = datetime.now(timezone(timedelta(hours=8))).date()
    return today - timedelta(days=today.weekday())


def compute(actor, plan, expected, relative=False):
    if plan.metric not in actor[3] or (
        plan.region is not None and plan.region not in actor[2]
    ):
        fail(403, "该指标或范围不可查询。")
    regions = [plan.region] if plan.region else list(actor[2])
    with closing(open_db()) as db:
        until = time.monotonic() + 5
        db.set_progress_handler(lambda: int(time.monotonic() > until), 10000)
        db.execute("PRAGMA query_only=ON")
        db.execute("BEGIN")
        snap = db.execute(
            "SELECT batch,start_day,end_exclusive FROM snapshot WHERE tenant=? AND complete=1",
            (actor[0],),
        ).fetchone()
        if not snap or not snap[0]:
            fail(409, "缺少完整批次。")
        batch, start, end = snap
        first, last = date.fromisoformat(start), date.fromisoformat(end)
        if last - first != timedelta(days=14) or first.weekday() != 0:
            fail(409, "需要两个相邻的完整自然周。")
        if not DEMO and (
            last > latest_monday() or (relative and last != latest_monday())
        ):
            fail(409, "上周数据尚未完整入库，请使用“最近完整周”或等待更新。")
        if expected and expected != snap:
            fail(409, "批次已变更，请新建问题。")
        middle = (first + timedelta(days=7)).isoformat()
        dim = {"total": "'合计'", "region": "region", "channel": "channel"}[plan.group]
        amount = {
            "net": "CASE WHEN kind='收' THEN cents ELSE -cents END",
            "paid": "CASE WHEN kind='收' THEN cents ELSE 0 END",
            "refund": "CASE WHEN kind='退' THEN cents ELSE 0 END",
        }[plan.metric]
        slots = ",".join("?" for _ in regions)
        # 动态部分仅来自固定表达式表，其余值一律绑定。
        sql = f"""SELECT {dim},day>=?,sum({amount}) FROM ledger
            WHERE tenant=? AND day>=? AND day<? AND state='成功' AND region IN ({slots})
            AND (? IS NULL OR channel=?) GROUP BY 1,2 ORDER BY 1,2 LIMIT 201"""
        results = db.execute(
            sql, [middle, actor[0], start, end, *regions, plan.channel, plan.channel]
        ).fetchall()
    if len(results) > 200:
        fail(409, "分组过多，请缩小范围。")
    pairs = {}
    for label, period, value in results:
        pairs.setdefault(label, [None, None])[period] = value

    def item(label, a, b):
        delta = None if a is None or b is None else b - a
        return dict(
            label=label,
            previous=a,
            current=b,
            delta=delta,
            growth=round(delta * 100 / a, 2) if delta is not None and a > 0 else None,
        )

    rows = [item(k, *v) for k, v in pairs.items()]
    totals = [
        sum(v[i] for v in pairs.values() if v[i] is not None)
        if any(v[i] is not None for v in pairs.values())
        else None
        for i in (0, 1)
    ]
    return snap, dict(
        start=start,
        middle=middle,
        end=end,
        batch=batch,
        rows=rows,
        total=item("合计", *totals),
    )


@app.get("/healthz")
def health():
    return {"status": "up"}


@app.get("/.well-known/staffos-manifest.yaml")
def manifest():
    return FileResponse(ROOT / "manifest.yaml", media_type="application/yaml")


@app.get("/catalog")
def catalog(request: Request):
    actor = principal(request)
    try:
        principal(request, True)
        can_query = True
    except HTTPException as exc:
        if exc.status_code != 403:
            raise
        can_query = False
    return {
        "regions": actor[2],
        "metrics": {k: METRICS[k] for k in actor[3]},
        "canQuery": can_query,
        "demo": DEMO,
        "model": bool(os.getenv("ASK_MODEL_URL")),
    }


@app.post("/ask")
def ask(value: Question, request: Request):
    actor = principal(request, True)
    prior = expected = None
    if value.parent:
        with lock:
            prev = history.get(value.parent)
        if not prev or prev[0] != actor or prev[1] <= time.monotonic():
            fail(409, "问题已过期或数据权限有变，请重新提问。")
        prior, expected = prev[2:]
    plan = interpret(value.text, prior, actor)
    if plan is None:
        names = "、".join(METRICS[k][0] for k in actor[3])
        choices = []
        if "销售额" in value.text and "净销售额" not in value.text:
            for k in actor[3]:
                candidate = value.text.replace("销售额", METRICS[k][0])
                if len(candidate) <= 180:
                    choices.append(candidate)
        return {
            "status": "clarify",
            "choices": choices,
            "message": f"请明确一个指标（{names}），可按区域或渠道拆分。目前比较最近完整批次的两周。",
        }
    try:
        snap, result = compute(actor, plan, expected, "上周" in value.text)
    except (sqlite3.Error, KeyError, OSError, ValueError, OverflowError):
        fail(503, "只读数据暂不可用，请检查批次与连接。")
    if principal(request, True) != actor:
        fail(403, "权限已变更，请重新查询。")
    token = secrets.token_urlsafe(18)
    with lock:
        now = time.monotonic()
        for key in list(history):
            if history[key][1] <= now:
                del history[key]
        if len(history) >= 2048:
            history.pop(next(iter(history)))
        history[token] = actor, now + 900, plan.model_dump(), snap
    return {
        "status": "ok" if result["rows"] else "empty",
        "id": token,
        "plan": plan.model_dump(),
        "definition": METRICS[plan.metric],
        "version": plan.metric + "@1",
        "regions": actor[2],
        "unit": "分",
        **result,
    }


if DEMO:

    @app.get("/")
    @app.get("/apps/askdata/")
    def ui():
        return FileResponse(ROOT / "web/index.html")

    app.add_api_route("/api/askdata/catalog", catalog, methods=["GET"])
    app.add_api_route("/api/askdata/ask", ask, methods=["POST"])
