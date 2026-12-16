"""在本地和 CI 使用相同的强制检查，报告缺失或没有实际测试均失败。"""

from pathlib import Path
import os
import sys
import subprocess
import shutil
import xml.etree.ElementTree as ET
import json
import re
import zipfile
from hashlib import sha256
import yaml
import jsonschema

root = Path(__file__).resolve().parents[1]
os.chdir(root)


def execute(*args, cwd=root):
    print(">>>", " ".join(args), flush=True)
    tool = args[0]
    if os.name == "nt" and tool in ("mvn", "npm"):
        tool += ".cmd"
    subprocess.run([shutil.which(tool) or tool, *args[1:]], check=True, cwd=cwd)


def require(ok, msg):
    if not ok:
        raise SystemExit(msg)


def contract():
    doc = yaml.safe_load(Path("manifest.yaml").read_text(encoding="utf8"))
    jsonschema.validate(
        doc,
        json.loads(
            Path("quality/product-manifest.schema.json").read_text(encoding="utf8")
        ),
    )
    require(doc["product"]["key"] == "askdata", "产品标识错误")
    routes = [(p["method"], p["url"]) for m in doc["menus"] for p in m["permissions"]]
    actual = []
    for path in Path("src/main/java").rglob("*.java"):
        for method, route in re.findall(
            r'@(Get|Post)Mapping\("([^"]+)"\)', path.read_text(encoding="utf8")
        ):
            if route != "/healthz":
                actual.append((method.upper(), route))
    # 同路径的通用看板按 dataset 参数分流，仍需匹配 StaffOS 既有的权限路由。
    variants = re.findall(
        r'@(Get|Post)Mapping\(value\s*=\s*"([^"]+)",\s*params\s*=\s*"dataset"\)',
        Path("src/main/java/io/staffos/askdata/DatasetBoards.java").read_text(
            encoding="utf8"
        ),
    )
    require(
        len(variants) == len(set(variants)) == 4
        and all((method.upper(), route) in actual for method, route in variants),
        "通用看板路由缺失或未注册",
    )
    require(
        sorted(routes) == sorted(actual) and len(routes) == len(set(routes)),
        "清单和控制器路由不一致",
    )
    codes = [p["code"] for m in doc["menus"] for p in m["permissions"]]
    require(
        len(set(codes)) == len(codes)
        and all(code.startswith("askdata:") for code in codes),
        "权限编码冲突",
    )
    for role in doc["roleTemplates"]:
        require(set(role["grants"]) <= set(codes + ["askdata:entry"]), "未声明权限")
    return doc["product"]["version"]


def junit(path):
    node = ET.parse(path).getroot()
    cases = list(node.iter("testcase"))
    require(
        cases
        and not any(list(node.iter(tag)) for tag in ("error", "failure", "skipped")),
        f"空测试、失败或跳过 {path}",
    )
    return len(cases)


def gates():
    version = contract()
    target = Path("target")
    summary = target / "checks.json"
    summary.unlink(missing_ok=True)
    execute("ruff", "check", "quality", "deploy", "verify_stage.py", "tests")
    execute("mvn", "-B", "-ntp", "clean", "verify")
    execute(
        sys.executable,
        "-m",
        "pytest",
        "-q",
        "tests",
        "--junitxml=target/regression.xml",
    )
    regressions = junit(target / "regression.xml")
    java = sum(junit(p) for p in target.glob("surefire-reports/TEST-*.xml"))
    require(java > 0, "没有 Java 测试")
    style = ET.parse(target / "checkstyle-result.xml")
    issues = list(style.iter("error"))
    require(
        not issues, "Checkstyle 存在错误或警告，请检查 target/checkstyle-result.xml"
    )
    line = ET.parse(target / "site/jacoco/jacoco.xml").find("./counter[@type='LINE']")
    covered = int(line.get("covered"))
    ratio = covered / (covered + int(line.get("missed")))
    require(ratio >= 0.70, "覆盖率不足")
    jar = target / "staffos-askdata.jar"
    with zipfile.ZipFile(jar) as z:
        require(
            z.read("META-INF/manifest.yaml") == Path("manifest.yaml").read_bytes()
            if "META-INF/manifest.yaml" in z.namelist()
            else z.read("BOOT-INF/classes/META-INF/manifest.yaml")
            == Path("manifest.yaml").read_bytes(),
            "构建清单不匹配",
        )
    for step in ["format:check", "lint"]:
        execute("npm", "run", step, cwd=root / "console")
    execute(
        "npm",
        "run",
        "test",
        "--",
        "--reporter=junit",
        "--outputFile=../target/vitest.xml",
        cwd=root / "console",
    )
    ui = junit(target / "vitest.xml")
    execute("npm", "run", "build", cwd=root / "console")
    require(
        not os.getenv("ASK_E2E_PORTAL"),
        "隔离检查不允许连接共享站点，请单独运行门户验收",
    )
    execute("npm", "run", "e2e", cwd=root / "console")
    count = junit(Path("console/test-results/e2e.xml"))
    execute(sys.executable, "quality/isolated_tenants.py")
    report = dict(
        version=version,
        javaTests=java,
        frontendTests=ui,
        lineCoverage=round(ratio * 100, 2),
        checkstyleErrors=0,
        checkstyleWarnings=sum(e.get("severity") == "warning" for e in issues),
        pythonTests=regressions,
        e2e=count,
        jar=sha256(jar.read_bytes()).hexdigest(),
        result="passed",
    )
    summary.write_text(json.dumps(report, indent=2), encoding="utf8")
    print(report)


if __name__ == "__main__":
    if sys.argv[1:] == ["contract"]:
        contract()
    else:
        gates()
