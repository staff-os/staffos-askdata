"""在离线出题机运行。先校验全部行，再生成分开的执行材料和答案。"""

import csv
import json
from pathlib import Path
from datetime import datetime, timezone
from hashlib import sha256
from blind import validate, check

base = Path(__file__).resolve().parent


def read_table(name, fields):
    with (base / name).open(encoding="utf-8-sig", newline="") as f:
        it = csv.DictReader(f)
        check(it.fieldnames == fields, name + " 请保留原始表头和列顺序")
        rows = list(it)
    table = {}
    for n, r in enumerate(rows, 2):
        check(None not in r and None not in r.values(), f"{name} 第 {n} 行列数不符")
        key = r["题号"].strip()
        check(key and key not in table, f"{name} 第 {n} 行题号缺失或重复")
        table[key] = {k: v.strip() for k, v in r.items()}
    return table


def publish():
    prompts = read_table(
        "试卷.csv", ["题号", "题型", "首问", "追问1", "追问2", "追问3", "追问4"]
    )
    answers = read_table(
        "答案.csv",
        [
            "题号",
            "指标",
            "分组",
            "区域",
            "渠道",
            "首问金额分",
            "追问1分",
            "追问2分",
            "追问3分",
            "追问4分",
        ],
    )
    check(set(prompts) == set(answers), "试卷与答案题号不一致")
    items = []
    keys = {}
    for key, row in prompts.items():
        kind = row["题型"]
        texts = [row["首问"]] + [row[f"追问{i}"] for i in range(1, 5)]
        while texts and not texts[-1]:
            texts.pop()
        check(texts and all(texts), key + " 请填写问题，不要跳过中间步骤")
        check(kind == "追问" or len(texts) == 1, key + " 只有追问链能有多步")
        items.append(dict(id=key, kind=kind, texts=texts))
        a = answers[key]
        amounts = [a["首问金额分"]] + [a[f"追问{i}分"] for i in range(1, 5)]
        if kind in ("歧义", "越界"):
            check(
                not any(v for k, v in a.items() if k != "题号"), key + " 此题答案应留空"
            )
            keys[key] = "clarify" if kind == "歧义" else "deny"
            continue
        check(not any(amounts[len(texts) :]), key + " 金额列多于问题数")
        try:
            numbers = [int(x) for x in amounts[: len(texts)]]
        except ValueError:
            raise ValueError(key + " 逐步金额必须填写整数分") from None
        if kind == "追问":
            check(
                not any(a[x] for x in ("指标", "分组", "区域", "渠道")),
                key + " 追问只需逐步金额",
            )
            keys[key] = numbers
        else:
            check(a["指标"] in ("net", "paid", "refund"), key + " 请检查指标")
            check(
                a["分组"] in ("total", "region", "channel", "both", "month"),
                key + " 请检查分组",
            )
            check(
                a["区域"]
                in ("", "华北", "华东", "华南", "华中", "东北", "西北", "西南"),
                key + " 请检查区域",
            )
            check(a["渠道"] in ("", "线上", "线下"), key + " 请检查渠道")
            keys[key] = dict(
                plan=dict(
                    metric=a["指标"],
                    group=a["分组"],
                    region=a["区域"] or None,
                    channel=a["渠道"] or None,
                ),
                current=numbers[0],
            )
    validate(items, keys)
    package = base / "封存"
    package.mkdir()
    send = package / "交执行方"
    send.mkdir()

    def put(file, data):
        raw = json.dumps(data, ensure_ascii=False, indent=2).encode("utf8")
        with file.open("xb") as f:
            f.write(raw)
        return sha256(raw).hexdigest()

    q = put(send / "questions.json", items)
    a = put(package / "answers.json", keys)
    digest = put(
        send / "seal.json",
        dict(questions=q, answers=a, time=datetime.now(timezone.utc).isoformat()),
    )
    print("已封存。请独立登记下方摘要，只移交「交执行方」目录。")
    print(digest)


if __name__ == "__main__":
    try:
        publish()
    except (ValueError, FileExistsError, KeyError) as exc:
        raise SystemExit(str(exc)) from None
