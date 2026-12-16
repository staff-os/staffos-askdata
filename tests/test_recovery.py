"""即使重算了清单摘要，也不能把旧页面、丢审批或越权算作切换成功。"""

import json
import shutil
from hashlib import sha256
from pathlib import Path

import pytest
import yaml
from quality.verify_recovery import verify


def test_entry_policy_mounted():
    compose = yaml.safe_load(Path("deploy/pilot.yaml").read_text(encoding="utf8"))
    mounts = compose["services"]["askdata-web"]["volumes"]
    assert "./askdata.conf:/etc/nginx/conf.d/default.conf:ro" in mounts
    config = Path("deploy/askdata.conf").read_text(encoding="utf8")
    assert 'add_header Cache-Control "no-store" always;' in config
    assert 'add_header Cache-Control "private, max-age=31536000, immutable";' in config


@pytest.mark.parametrize(
    "key", ["script", "cache", "approval", "denied", "deniedAudit", "data"]
)
def test_reject_broken_restore(tmp_path, key):
    src = Path("tests/fixtures")
    root = tmp_path / "P0-应用回退"
    shutil.copytree(src / root.name, root)
    for group in ("P0-05-智能问数", "P0-06-BI看板"):
        (tmp_path / group).mkdir()
        for file in ("assets.json", "checks.json", "connection-lab.json"):
            shutil.copyfile(src / group / file, tmp_path / group / file)
    verify(root)
    proof = root / "recovery.json"
    manifest = root / "evidence.json"
    data = json.loads(proof.read_text(encoding="utf8"))
    initial, previous, restored = data["steps"]
    restored[key] = dict(
        script=previous["script"],
        cache="public",
        approval="0",
        denied=200,
        deniedAudit=initial["deniedAudit"],
        data="0" * 64,
    )[key]
    proof.write_text(json.dumps(data), encoding="utf8")
    files = json.loads(manifest.read_text(encoding="utf8"))
    files[proof.name] = sha256(proof.read_bytes()).hexdigest()
    manifest.write_text(json.dumps(files), encoding="utf8")
    with pytest.raises(AssertionError):
        verify(root)
