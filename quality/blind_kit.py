"""用与现场相同的判分代码构建离线出题包。"""

import argparse
import csv
from io import StringIO
import json
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

if __package__:
    from .blind import COUNTS, public_hashes
else:
    from blind import COUNTS, public_hashes


def build(path):
    base = Path(__file__).resolve().parent
    prompts, answers = StringIO(newline=""), StringIO(newline="")
    question, answer = csv.writer(prompts), csv.writer(answers)
    question.writerow(["题号", "题型", "首问", "追问1", "追问2", "追问3", "追问4"])
    answer.writerow(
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
        ]
    )
    for prefix, (kind, count) in zip("ABCD", COUNTS.items(), strict=True):
        for n in range(1, count + 1):
            key = f"{prefix}{n:02d}"
            question.writerow([key, kind] + [""] * 5)
            answer.writerow([key] + [""] * 9)
    with ZipFile(path, "x", ZIP_DEFLATED) as kit:
        for name in ("出题与交接.md", "合成账本.csv", "prepare.py"):
            kit.write(base / "kit" / name, name)
        for name in ("blind.py", "marking.py"):
            kit.write(base / name, name)
        kit.writestr("public-hashes.json", json.dumps(sorted(public_hashes())))
        kit.writestr("试卷.csv", prompts.getvalue().encode("utf-8-sig"))
        kit.writestr("答案.csv", answers.getvalue().encode("utf-8-sig"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", type=Path)
    build(parser.parse_args().path)
