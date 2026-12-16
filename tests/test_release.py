import json
import hashlib
from pathlib import Path
from verify_stage import evidence, verify


def test_current_order(capsys, tmp_path):
    folder = Path(__file__).resolve().parents[1] / "docs"
    for p in folder.glob("*.csv"):
        (tmp_path / p.name).write_bytes(p.read_bytes())
    assert not verify(tmp_path, "P2")
    assert "未进入，前级未通过" in capsys.readouterr().out


def test_digest(tmp_path):
    artifact = tmp_path / "output"
    artifact.write_bytes(b"sample")
    data = dict(
        version="test",
        case="01A",
        result="passed",
        sha256={"output": hashlib.sha256(b"sample").hexdigest()},
    )
    (tmp_path / "proof.json").write_text(json.dumps(data))
    assert evidence(tmp_path, "proof.json", "test", "01A")
    assert not evidence(tmp_path, "proof.json", "test", "01B")
    assert not evidence(tmp_path, "proof.json", "old", "01A")
    artifact.write_bytes(b"changed")
    assert not evidence(tmp_path, "proof.json", "test", "01A")
    assert not evidence(tmp_path, "missing.json", "test", "01A")
