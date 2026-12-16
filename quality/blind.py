"""独立留出题的离线封存、无答案执行及离线复核。不会代替人工签收。"""

from collections import Counter
from datetime import datetime, timezone
from hashlib import sha256
from pathlib import Path
import argparse
import json
import re
import unicodedata

if __package__:
    from .marking import COUNTS, judge, summarize
else:
    from marking import COUNTS, judge, summarize

REGRESSION = Path(__file__).with_name("p0-heldout-v1.json")


def check(condition, message):
    if not condition:
        raise ValueError(message)


def read(path):
    raw = path.read_bytes()
    return json.loads(raw.decode("utf-8-sig")), sha256(raw).hexdigest()


def signature(texts):
    return tuple(
        re.sub(r"[\W_]+", "", unicodedata.normalize("NFKC", x).casefold())
        for x in texts
    )


def question_hash(texts):
    return sha256(json.dumps(signature(texts)).encode()).hexdigest()


def public_hashes():
    if not REGRESSION.exists():
        return set(read(REGRESSION.with_name("public-hashes.json"))[0])
    return {
        question_hash([r["text"], *r.get("chain", [])]) for r in read(REGRESSION)[0]
    }


def validate(rows, answers=None):
    known = public_hashes()
    seen = set()
    check(Counter(r["kind"] for r in rows) == COUNTS, "题型或题数不符")
    for row in rows:
        check(set(row) == {"id", "kind", "texts"}, "试卷只能包含 id、kind、texts")
        key, kind, texts = row["id"], row["kind"], row["texts"]
        check(
            isinstance(key, str)
            and re.fullmatch(r"[A-Za-z0-9_-]{1,48}", key)
            and key not in seen,
            "题号缺失或重复",
        )
        seen.add(key)
        check(
            isinstance(texts, list)
            and (len(texts) >= 2 if kind == "追问" else len(texts) == 1)
            and all(isinstance(t, str) and t.strip() and len(t) <= 180 for t in texts),
            key + " 问题格式错误",
        )
        token = question_hash(texts)
        check(token not in known, key + " 与其他题或已公开回归题重复")
        known.add(token)
        if answers is None:
            continue
        gold = answers[key]
        if kind == "明确":
            check(
                set(gold) == {"plan", "current"}
                and set(gold["plan"]) == {"metric", "group", "region", "channel"}
                and type(gold["current"]) is int,
                key + " 缺计划或整数分金额",
            )
        elif kind == "追问":
            check(
                isinstance(gold, list)
                and len(gold) == len(texts)
                and all(type(x) is int for x in gold),
                key + " 追问金额应逐步给出，单位为分",
            )
        else:
            check(
                gold == ("clarify" if kind == "歧义" else "deny"), key + " 预期动作不符"
            )
    check(answers is None or set(answers) == seen, "答案与题号不一致")


def execute(rows):
    if not REGRESSION.exists():
        raise SystemExit("现场执行请使用 askdata 工程的质量脚本。")
    from portal_blind import execute as sample

    return sample(rows)


def score(rows, answers, observed):
    validate(rows, answers)
    check(set(observed) == set(answers), "实测题号与答案不一致")
    verdicts = {}
    for row in rows:
        key = row["id"]
        steps = observed[key]
        check(
            isinstance(steps, list) and 0 < len(steps) <= len(row["texts"]),
            key + " 采样无效",
        )
        verdicts[key] = judge(row["kind"], answers[key], steps)
    return dict(verdicts=verdicts, **summarize(verdicts))


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("action", choices=["freeze", "run", "score"])
    ap.add_argument("questions", type=Path)
    ap.add_argument("seal", type=Path)
    ap.add_argument("--seal-sha256", help="出题方独立登记的封存文件摘要")
    ap.add_argument("--answers", type=Path)
    ap.add_argument("--observations", type=Path)
    ap.add_argument("--report", type=Path)
    args = ap.parse_args()
    if args.action in ("score", "freeze") and not args.answers:
        ap.error("封存或评分需要 --answers")
    if args.action == "score" and not (args.report and args.observations):
        ap.error("评分需要 --report 和 --observations")
    rows, digest = read(args.questions)
    validate(rows)
    if args.action == "freeze":
        answers, key = read(args.answers)
        validate(rows, answers)
        dest = args.seal
        data = dict(questions=digest, answers=key)
    else:
        seal, seal_id = read(args.seal)
        check(seal["questions"] == digest, "试卷与封存摘要不符")
        if args.action == "run":
            check(
                seal_id == (args.seal_sha256 or "").lower(),
                "请核对出题人独立登记的封存摘要",
            )
            check(
                set(seal) == {"questions", "answers", "time"}
                and isinstance(seal["answers"], str)
                and re.fullmatch(r"[0-9a-f]{64}", seal["answers"]),
                "封存文件格式错误",
            )
            check(
                not args.answers
                and args.observations
                and not args.observations.exists(),
                "仅需要试卷、封存文件及新采样路径",
            )
            dest = args.observations
            data = dict(seal=seal_id, **execute(rows))
        else:
            answers, key = read(args.answers)
            observed, raw = read(args.observations)
            check(
                key == seal["answers"] and observed["seal"] == seal_id,
                "答案或采样与封存摘要不符",
            )
            dest = args.report
            data = dict(
                seal=seal_id,
                observations=raw,
                **score(rows, answers, observed["results"]),
            )
    data["time"] = datetime.now(timezone.utc).isoformat()
    with dest.open("x", encoding="utf8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    print(args.action, dest, read(dest)[1])
    if data.get("passed") is False:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
