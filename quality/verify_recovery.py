"""离线复核 P0 应用回退演练，按版本分别检查真实制品与数据连续性。"""

from hashlib import sha256
import json
from pathlib import Path


def verify(root, *, basis=False, versions=None):
    if not __debug__:
        raise RuntimeError("不能禁用断言")

    def read(folder, name):
        return json.loads((folder / name).read_text(encoding="utf8"))

    previous = root.parent / ("P0-01-选表" if basis else "P0-05-智能问数")
    current = root.parent / ("P0-05-结果来源" if basis else "P0-06-BI看板")
    if versions:
        current, previous = versions
    checks = read(root, "evidence.json")
    expected = {
        "current.png",
        "previous.png",
        "restored.png",
        "recovery.json",
    }
    if basis:
        expected.update({"current-basis.png", "restored-basis.png"})
    if versions:
        expected.update(
            {"current-basis.png", "previous-basis.png", "restored-basis.png"}
        )
    assert set(checks) == expected
    for filename in expected - {"recovery.json"}:
        assert (root / filename).read_bytes().startswith(b"\x89PNG\r\n\x1a\n")
    for filename, digest in checks.items():
        assert sha256((root / filename).read_bytes()).hexdigest() == digest
    data = read(root, "recovery.json")
    baseline = read(current, "connection-lab.json")
    assert data["cleanup"] and data["host"] == baseline["host"] == "192.0.2.60"
    assert data["services"] == baseline["services"]
    assert (
        data["release"] == baseline["release"] and data["previous"] != data["release"]
    )
    assert (
        len(data["archive"]) == 64
        and data["backupJar"] == read(previous, "checks.json")["jar"]
    )
    for name in ("rollback", "restore"):
        change = data[name]
        assert change["sequential"]
        assert change["labGatewayRestarted"] == (
            change["apiAddressChanged"] or change["webAddressChanged"]
        )
    csv = data["csv"]
    assert csv["digest"] == baseline["published"][0]["digest"]
    assert (csv["total"]["previous"], csv["total"]["current"]) == (100000000, 80000000)
    cases = dict(
        wrongCent="控制数不符", foreign="其他租户", duplicate="重复", period="日期超出"
    )
    assert csv["rejected"].keys() == cases.keys()
    for key, reason in cases.items():
        sample = csv["rejected"][key]
        assert sample["http"] == 422 and reason in sample["reason"]
    assert set(data["rotation"]) == {"postgres", "mysql"}
    for engine, entry in data["rotation"].items():
        assert entry["versions"] == [1, 2] and entry["allowed"] == ["sales_view"]
        assert entry["failedSave"] == entry["oldBlocked"] == 502
        assert entry["missingColumn"] == 422 and "缺少必需列" in entry["failure"]
        assert entry["rows"] == 8 and entry["published"] == 1
        assert entry["digest"] == baseline["published"][0]["digest"]
    steps = data["steps"]
    assert [r["name"] for r in steps] == ["current", "previous", "restored"]
    for i, (item, folder) in enumerate(
        zip(steps, (current, previous, current), strict=True)
    ):
        if versions:
            assert item["basis"] is True
        elif basis:
            assert item["basis"] is (folder == current)
        assert item["jar"] == read(folder, "checks.json")["jar"]
        assert item["assets"] == read(folder, "assets.json")
        assert "no-store" in item["cache"].split(", ")
        assert (
            item["nginx"]
            == sha256(Path("deploy/askdata.conf").read_bytes()).hexdigest()
        )
        assert "console/dist/assets/" + item["script"].split("/")[-1] in item["assets"]
        assert (item["script"] == steps[0]["script"]) == (i != 1)
        assert item["release"] == "source-" + item["jar"][:8]
        assert item["release"] == data["previous" if i == 1 else "release"]
        assert item["data"] == steps[0]["data"] and len(item["data"]) == 64
        assert item["approval"] == steps[0]["approval"]
        assert item["previews"] == {"postgres": 8, "mysql": 8}
        assert not item["credentialEcho"]
        assert (
            item["headquarters"] == 80000000
            and item["east"] == 35000000
            and item["denied"] == 403
        )
        events = list(map(int, item["deniedAudit"]))
        assert len(events) == i + 1 and events == sorted(set(events), reverse=True)
        assert min(events) > int(item["approval"])
        if i:
            assert item["deniedAudit"][1:] == steps[i - 1]["deniedAudit"]
    print("两库轮换、缺列恢复、旧版回退与重新部署，审批、撤权和审计证据一致")


if __name__ == "__main__":
    verify(Path("docs/验证记录/P0-应用回退"))
    verify(Path("docs/验证记录/P0-结果来源回退"), basis=True)
