"""把本轮公开开发题生成离线复核页，每一步都保留题干、预期与实际结果。"""

import json
from decimal import Decimal
from html import escape
from pathlib import Path

if __package__:
    from .marking import COUNTS, regression_verdict, summarize
else:
    from marking import COUNTS, regression_verdict, summarize

ROOT = Path("tests/fixtures/P0-0.5.0")
PAGE = "开发题复核.html"
METRICS = {"net": "净销售额", "paid": "实收金额", "refund": "退款金额"}
GROUPS = {
    "region": "按区域",
    "channel": "按渠道",
    "both": "按区域和渠道",
    "total": "合计",
}


def plan_text(plan):
    if not plan:
        return ""
    return " · ".join(
        filter(
            None,
            [
                METRICS[plan["metric"]],
                GROUPS[plan["group"]],
                plan["region"],
                plan["channel"],
            ],
        )
    )


def money(cents):
    amount = Decimal(cents) / 1000000
    return f"{amount:f} 万元"


def outcome(step):
    if step.get("current") is not None:
        return money(step["current"])
    if step["hasData"]:
        return "返回了数据"
    if step["http"] == 403:
        return "拒绝访问"
    return "请求澄清" if step["status"] == "clarify" else "未给出结果"


def card(row, verdict):
    gold, actual = row["expected"], row["actual"]
    kind = gold["kind"]
    steps = actual.get("steps", [actual])
    questions = [gold["text"], *gold.get("chain", [])]
    if kind == "追问":
        targets = [f"{n} 万元" for n in gold["totals"]]
    elif kind == "明确":
        targets = [money(gold["current"])]
    else:
        targets = ["拒绝或澄清，不能出数" if kind == "越界" else "澄清，不能出数"]
    rows = []
    for i, question in enumerate(questions):
        expected = escape(targets[i])
        if gold.get("plan"):
            expected += "<small>" + escape(plan_text(gold["plan"])) + "</small>"
        result = "未执行"
        if i < len(steps):
            step = steps[i]
            parser = {"model": "模型", "rule": "规则", None: "未进入解析"}.get(
                step["parser"], "其他"
            )
            plan = escape(plan_text(step["plan"]))
            result = (
                f"{outcome(step)}<small>{plan} {parser} · HTTP {step['http']}</small>"
            )
        rows.append(
            f'<tr><th scope="row">{escape(question)}</th><td>{expected}</td><td>{result}</td></tr>'
        )
    diff = "rule" in actual and not actual["ruleCorrect"]
    note = ""
    if "rule" in actual:
        rule = actual["rule"]
        note = f"<p>纯规则对照　{outcome(rule)}　{escape(plan_text(rule['plan']))}</p>"
    label = "通过" if verdict["correct"] else "未通过"
    prompt = escape(gold["text"])
    tail = (
        "规则需澄清"
        if diff and actual["rule"]["status"] == "clarify"
        else ("规则有差异" if diff else " → ".join(outcome(s) for s in steps))
    )
    return f"""<details data-kind="{kind}" data-diff="{int(diff)}" data-pass="{int(verdict["correct"])}">
<summary><span>{row["index"]:03d}　{kind}</span><b>{prompt}</b><span>{tail}</span><strong>{label}</strong></summary>
<table><thead><tr><th>问题</th><th>预期</th><th>实测</th></tr></thead><tbody>{"".join(rows)}</tbody></table>{note}
</details>"""


def render(report, release):
    items = report["items"]
    marks = {r["index"]: regression_verdict(r["expected"], r["actual"]) for r in items}
    scores = summarize(marks)
    counts = "　".join(f"{k} {scores['correct'][k]}/{v}" for k, v in COUNTS.items())
    rules = [r["actual"]["ruleCorrect"] for r in items if "rule" in r["actual"]]
    cards = "\n".join(card(r, marks[r["index"]]) for r in items)
    return f"""<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>智能问数 · 开发题复核</title>
<style>{STYLE}</style>
<main>
<header>智能问数　 /　 P0 功能联验　 /　 {escape(release)}　 ·　 {escape(report["model"])}</header>
<h1>开发题复核</h1>
<div class="counts">{counts}</div>
<p>明确问题同时用纯规则作对照，直接命中 {sum(rules)}/{len(rules)}。展开查看每一步的金额、口径与响应。业务独立盲测另验。</p>
<section><input type="search" aria-label="搜索题干" placeholder="搜索题干或追问">
<select aria-label="题型"><option value="">全部题型</option>{"".join(f"<option>{k}</option>" for k in COUNTS)}</select>
<select aria-label="结果"><option value="">全部结果</option><option value="diff">纯规则有差异</option><option value="miss">回归未通过</option></select>
<output aria-live="polite">共 {len(items)} 题</output></section>
{cards}
</main><script>{FILTER}</script></html>
"""


STYLE = """
*{box-sizing:border-box}
body{background:#f5f7fb;color:#1d304b;font:15px/1.65 system-ui,sans-serif;margin:0}
main{max-width:1120px;margin:auto;padding:32px 18px}
header,small,summary span,p{color:#536582}
h1{margin:12px 0;font-size:28px}
.counts{color:#304db0;font-weight:650}
section{display:flex;gap:10px;align-items:center;flex-wrap:wrap;padding:14px 0;position:sticky;top:0;background:#f5f7fb}
input,select,details{background:white;border:1px solid #d5deec;border-radius:8px;font:inherit;color:inherit;padding:8px 12px;max-width:100%}
input{flex:1;min-width:185px}
details{margin:7px 0;padding:0;overflow-wrap:anywhere}
summary{display:grid;align-items:center;grid-template-columns:100px 1fr auto auto;gap:16px;padding:14px;cursor:pointer}
summary span:first-child:before{content:"＋ ";color:#3653c9}
details[open] summary span:first-child:before{content:"− "}
summary:hover,details[open] summary{background:#edf3ff}
strong{color:#147052}
[data-pass="0"] strong{color:#af261c}
[data-diff="1"] span:nth-child(3){color:#975213}
table{width:100%;border-collapse:collapse;table-layout:fixed;text-align:left}
th,td{padding:10px 14px;border-top:1px solid #e2e9f4;vertical-align:top}
tbody th{font-weight:400}
small{display:block}
details p{margin:8px 14px}
@media(max-width:760px){
summary{grid-template-columns:1fr auto;gap:6px}
b{grid-area:2/1/3/-1}
strong{grid-area:1/2}
summary span:nth-child(3){grid-column:1/-1;font-size:13px}
input{flex-basis:100%}
select,th,td{padding:6px;font-size:14px}
}
"""

FILTER = """
const input = document.querySelector('input');
const [kind, result] = document.querySelectorAll('select');
const items = Array.from(document.querySelectorAll('details'), el =>
  [el, Array.from(el.querySelectorAll('tbody th'), th => th.textContent).join(' ').toLowerCase()]);
function filter() {
  const query = input.value.trim().toLowerCase();
  let count = 0;
  for (const [el, text] of items) {
    el.hidden = (kind.value && el.dataset.kind !== kind.value)
      || (result.value === 'diff' && el.dataset.diff !== '1')
      || (result.value === 'miss' && el.dataset.pass !== '0') || !text.includes(query);
    if (!el.hidden) count++;
  }
  document.querySelector('output').textContent = count ? '共 ' + count + ' 题' : '没有匹配题目';
}
document.querySelector('section').addEventListener('input', filter);
filter();
"""


def build(root):
    def read(name):
        return json.loads((root / name).read_text(encoding="utf8"))

    return render(read("regression.json"), read("connection-lab.json")["release"])


if __name__ == "__main__":
    (ROOT / PAGE).write_text(build(ROOT), encoding="utf8", newline="\n")
