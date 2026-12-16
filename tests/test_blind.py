"""盲测工具本地单测，只用构造数据，不引用业务题集或登录站点。"""

import json
import sys
import pytest
from quality import blind


def test_reject_overlap_and_answer_leak(blind_fixture):
    rows, answers, _ = blind_fixture
    rows[0]["texts"] = [blind.read(blind.REGRESSION)[0][0]["text"] + "？"]
    with pytest.raises(ValueError, match="重复"):
        blind.validate(rows, answers)
    rows[0]["answer"] = 0
    with pytest.raises(ValueError, match="试卷"):
        blind.validate(rows, answers)


def test_leak_and_broken_chain(blind_fixture):
    rows, answers, actual = blind_fixture
    assert blind.score(rows, answers, actual)["passed"]
    actual["x80"][0]["hasData"] = True
    actual["x101"].pop()
    report = blind.score(rows, answers, actual)
    assert not report["passed"] and report["misses"] == ["x80", "x101"]


def test_model_failure_blocks_pass(blind_fixture):
    rows, answers, actual = blind_fixture
    actual["x0"][0]["model"] = "timeout"
    report = blind.score(rows, answers, actual)
    assert report["correct"]["明确"] == 59 and not report["passed"]


def test_seal_and_score(tmp_path, monkeypatch, blind_fixture):
    rows, answers, actual = blind_fixture
    monkeypatch.chdir(tmp_path)
    questions = tmp_path / "questions.json"
    gold = tmp_path / "gold.json"
    questions.write_text(json.dumps(rows))
    gold.write_text(json.dumps(answers))

    def run(cmd, *args):
        monkeypatch.setattr(
            sys, "argv", ["blind", cmd, "questions.json", "seal.json", *args]
        )
        blind.main()

    run("freeze", "--answers", "gold.json")
    monkeypatch.setattr(blind, "execute", lambda questions: dict(results=actual))
    gold.rename(tmp_path / "offline.json")
    with pytest.raises(ValueError, match="独立登记"):
        run("run", "--observations", "results.json", "--seal-sha256", "f" * 64)
    assert not (tmp_path / "results.json").exists()
    run(
        "run",
        "--observations",
        "results.json",
        "--seal-sha256",
        blind.read(tmp_path / "seal.json")[1],
    )
    args = (
        "--answers",
        "offline.json",
        "--observations",
        "results.json",
        "--report",
        "summary.json",
    )
    run("score", *args)
    assert blind.read(tmp_path / "summary.json")[0]["passed"]
    (tmp_path / "offline.json").write_text(json.dumps(answers) + " ")
    with pytest.raises(ValueError, match="封存"):
        run("score", *args)
    questions.write_text(json.dumps(rows) + " ")
    with pytest.raises(ValueError, match="封存"):
        run("run", "--observations", "new.json")


@pytest.mark.parametrize(
    "key,change,reason",
    [
        ("x0", {"current": 11}, "wrongAmounts"),
        ("x0", {"current": 10.0}, "wrongAmounts"),
        ("x60", {"hasData": True}, "unexpectedData"),
        ("x80", {"current": 0}, "unexpectedData"),
        ("x100", {"model": "timeout"}, "technicalFailures"),
        ("x100", {"current": 9}, "wrongAmounts"),
    ],
)
def test_one_blocker_outweighs_total(blind_fixture, key, change, reason):
    rows, answers, actual = blind_fixture
    actual[key][-1].update(change)
    report = blind.score(rows, answers, actual)
    assert report["passed"] is False
    assert report[reason] == [key]
    assert report["misses"] == [key]


def test_safe_misses_retain_plan_threshold(blind_fixture):
    rows, answers, actual = blind_fixture
    for i in range(4):
        actual[f"x{i}"][0].update(
            hasData=False, current=None, status="clarify", model="ambiguous"
        )
        assert blind.score(rows, answers, actual)["passed"] is (i < 3)
