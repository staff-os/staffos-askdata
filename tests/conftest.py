"""独立试卷流程的虚构输入，仅用于临时目录。"""

import pytest
from quality import blind


@pytest.fixture
def blind_fixture():
    rows = []
    answers = {}
    observed = {}
    for kind, count in blind.COUNTS.items():
        for i in range(count):
            key = "x" + str(len(rows))
            texts = ["测试用例" + key]
            step = dict(http=200, hasData=False, model="ok", status="ok")
            if kind == "明确":
                gold = dict(
                    current=10,
                    plan=dict(metric="net", group="total", region=None, channel=None),
                )
                step.update(**gold, hasData=True, parser="model")
            elif kind == "追问":
                gold = [10, 10]
                texts.append("切换渠道")
                step.update(current=10, hasData=True)
            elif kind == "歧义":
                gold = "clarify"
                step.update(status="clarify", model="ambiguous")
            else:
                gold = "deny"
                step.update(http=403, model=None)
            answers[key] = gold
            rows.append(dict(id=key, kind=kind, texts=texts))
            observed[key] = [step.copy() for _ in texts]
    return rows, answers, observed
