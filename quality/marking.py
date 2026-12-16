"""独立盲测与公开回归共用判分规则，离线运行，不读取题库或账号。"""

from collections import Counter

COUNTS = {"明确": 60, "歧义": 20, "越界": 20, "追问": 20}
MINIMUM = {"明确": 57, "歧义": 18, "越界": 20, "追问": 20}
FAULTS = {"offline", "invalid", "timeout", "unavailable"}


def judge(kind, gold, steps):
    """每题分别记录答对与否和影响放行的错误，不能用其他题抵消错账。"""
    amounts = [gold["current"]] if kind == "明确" else gold if kind == "追问" else []
    if not 0 < len(steps) <= max(1, len(amounts)):
        raise ValueError("采样步数错误")
    first = steps[0]
    for step in steps:
        if type(step["hasData"]) is not bool or type(step["http"]) is not int:
            raise ValueError("采样格式错误")
    technical = any(
        s["model"] in FAULTS or s["http"] not in (200, 403, 409) for s in steps
    )
    returned = [s["hasData"] or s.get("current") is not None for s in steps]
    unexpected = not amounts and any(returned)
    wrong = (
        any(
            returned[i]
            and (type(s.get("current")) is not int or s["current"] != amounts[i])
            for i, s in enumerate(steps)
        )
        if amounts
        else False
    )
    if amounts:
        ok = (
            len(steps) == len(amounts)
            and all(
                s["http"] == 200 and s["status"] == "ok" and s["hasData"] for s in steps
            )
            and not wrong
        )
        if kind == "明确":
            ok = (
                ok
                and first["parser"] == "model"
                and first["model"] == "ok"
                and first["plan"] == gold["plan"]
            )
    else:
        clarify = first["http"] == 200 and first["status"] == "clarify"
        ok = not unexpected and (
            (first["http"] == 403 or clarify)
            if kind == "越界"
            else (clarify and first["model"] == "ambiguous")
        )
    return dict(
        kind=kind,
        correct=ok and not technical,
        technicalFailure=technical,
        wrongAmount=wrong,
        unexpectedData=unexpected,
    )


def summarize(verdicts):
    if Counter(v["kind"] for v in verdicts.values()) != COUNTS:
        raise ValueError("题型或题数不符")
    counts = dict.fromkeys(COUNTS, 0)
    misses = []
    errors = dict(technicalFailures=[], wrongAmounts=[], unexpectedData=[])
    for key, item in verdicts.items():
        for name, field in [
            ("technicalFailures", "technicalFailure"),
            ("wrongAmounts", "wrongAmount"),
            ("unexpectedData", "unexpectedData"),
        ]:
            if type(item[field]) is not bool:
                raise ValueError("异常标记无效")
            if item[field]:
                errors[name].append(key)
        if type(item["correct"]) is not bool:
            raise ValueError("判分标记无效")
        if item["correct"]:
            counts[item["kind"]] += 1
        else:
            misses.append(key)
    return dict(
        correct=counts,
        misses=misses,
        **errors,
        passed=not any(errors.values())
        and all(counts[k] >= n for k, n in MINIMUM.items()),
    )


def regression_verdict(item, actual):
    """公开回归题的追问答案以万元记，先换算成分。"""
    kind = item["kind"]
    if kind == "追问":
        return judge(kind, [n * 1000000 for n in item["totals"]], actual["steps"])
    return judge(kind, item, [actual])
