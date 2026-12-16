"""使用临时虚构数据演练出题机的 CSV 封存和离线判分。"""

import csv
import json
import subprocess
import sys
from zipfile import ZipFile
from quality import blind, blind_kit


def test_offline_handoff(tmp_path, blind_fixture):
    file = tmp_path / "kit.zip"
    blind_kit.build(file)
    with ZipFile(file) as kit:
        assert len(kit.namelist()) == 8
        assert not {
            "portal_blind.py",
            "p0-heldout-v1.json",
            "questions.json",
            "answers.json",
        } & set(kit.namelist())
        kit.extractall(tmp_path)
    assert set(blind.read(tmp_path / "public-hashes.json")[0]) == blind.public_hashes()
    rows, _, actual = blind_fixture
    results = {}
    for filename, offset in (("试卷.csv", 2), ("答案.csv", 1)):
        path = tmp_path / filename
        with path.open(encoding="utf-8-sig", newline="") as source:
            header, *table = csv.reader(source)
        for row, fixture in zip(table, rows, strict=True):
            assert not any(row[offset:])
            kind = fixture["kind"]
            results[row[0]] = actual[fixture["id"]]
            if offset == 2:
                assert row[1] == kind
                row[2 : 2 + len(fixture["texts"])] = fixture["texts"]
            elif kind == "明确":
                row[1:3] = ["net", "total"]
                row[5] = "10"
            elif kind == "追问":
                row[5:7] = ["10", "10"]
        with path.open("w", encoding="utf-8-sig", newline="") as out:
            csv.writer(out).writerows([header, *table])

    def cli(*args, code=0):
        result = subprocess.run(
            [sys.executable, "-B", *args], cwd=tmp_path, capture_output=True
        )
        assert result.returncode == code, result.stderr
        return result.stdout

    output = cli("prepare.py")
    handoff = tmp_path / "封存/交执行方"
    assert {p.name for p in handoff.iterdir()} == {"questions.json", "seal.json"}
    seal = blind.read(handoff / "seal.json")[1]
    assert seal.encode() in output
    for label, cents, code in [("ok", 10, 0), ("error", 11, 1)]:
        results["A01"][0]["current"] = cents
        (tmp_path / "observations.json").write_text(
            json.dumps(dict(seal=seal, results=results))
        )
        report = label + ".json"
        cli(
            "blind.py",
            "score",
            handoff / "questions.json",
            handoff / "seal.json",
            "--answers",
            "封存/answers.json",
            "--observations",
            "observations.json",
            "--report",
            report,
            code=code,
        )
        score = blind.read(tmp_path / report)[0]
        assert score["passed"] is (code == 0)
        assert score["wrongAmounts"] == (["A01"] if code else [])
