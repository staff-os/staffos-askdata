"""开发题页面按原始响应复算，支持不联网复核。"""

import json

from quality import regression_review as review


def report():
    return json.loads((review.ROOT / "regression.json").read_bytes())


def test_review_has_all_questions_and_steps():
    html = review.build(review.ROOT)
    assert html.count("<details ") == 120
    assert html.count('data-diff="1" data-pass="1"') == 36
    assert html.count('scope="row"') == sum(
        1 + len(row["expected"].get("chain", [])) for row in report()["items"]
    )
    assert 'src="http' not in html


def test_review_recomputes_wrong_amount_and_escapes_text():
    data = report()
    first = data["items"][0]
    first["actual"]["current"] += 1
    first["expected"]["text"] = "<img src=x>"
    html = review.render(data, "candidate")
    assert "明确 59/60" in html and "<strong>未通过</strong>" in html
    assert "&lt;img src=x&gt;" in html and "<img src=x>" not in html


def test_review_keeps_missing_followup_visible():
    data = report()
    last = data["items"][-1]
    last["actual"]["steps"].pop()
    html = review.render(data, "candidate")
    assert "追问 19/20" in html and "<td>未执行</td>" in html
