"""浏览器回归专用回环网关，不连接真实 StaffOS，不加载业务环境变量。"""

import json
import os
import subprocess
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import mimetypes
import yaml

root = Path(__file__).resolve().parents[1]
dist = (root / "console/dist").resolve()
origin = "http://127.0.0.1:21332"
permissions = yaml.safe_load((root / "manifest.yaml").read_text(encoding="utf8"))[
    "roleTemplates"
][1]["grants"]
config = root / "target/test-sources.json"
config.write_text("{}")


class LocalServer(ThreadingHTTPServer):
    # 多个懒加载资源和接口同时请求时，避免回环网关的默认等待队列溢出。
    request_queue_size = 64


class Gateway(BaseHTTPRequestHandler):
    platform_tenant = 0
    tenant = 0
    locked = False
    uid = 2001

    def reply(self, code, body, content="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", content)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/workspace/askdata":
            return self.reply(
                200,
                b'<!doctype html><html lang="zh-CN"><title>Test</title><body style="margin:0"><iframe title="Askdata" style="height:100vh;width:100%;border:0" src="/apps/askdata/"></iframe></body></html>',
                "text/html",
            )
        if self.path.startswith("/api/iam/orgs/tree"):
            org = dict(
                id=912345678901234567,
                orgName="门店运营部",
                orgCode="SHOP",
                status=1,
                children=[],
            )
            return self.reply(200, json.dumps(dict(code=200, data=[org])).encode())
        if self.path.startswith("/api/iam/users"):
            second = "817233" in self.path
            teammate = "817234" in self.path
            member = dict(
                id=817233 if second else 234,
                username="817233" if second else "linjun",
                realName="顾晓" if second else "林君",
                primaryOrgName="仓储部",
                primaryOrgId=52 if second else None,
                status=1,
                locked=False,
                pwdMustChange=False,
            )
            if teammate:
                member.update(
                    id=817234,
                    username="817234",
                    realName="许晴",
                    primaryOrgName="门店运营部",
                    primaryOrgId=912345678901234567,
                )
            return self.reply(
                200,
                json.dumps(
                    dict(
                        code=200,
                        data=member
                        if self.path.endswith(("/234", "/817233", "/817234"))
                        else dict(items=[member], total=1),
                    )
                ).encode(),
            )
        if self.path == "/auth/me":
            return self.reply(
                200,
                json.dumps(
                    dict(
                        code=200,
                        data=dict(
                            user=dict(
                                userId=self.uid,
                                tenantId=self.tenant,
                                locked=self.locked,
                                pwdMustChange=False,
                                primaryOrgId=13,
                            ),
                            products=[dict(productKey="askdata")],
                            permissions=[*permissions, "iam:user:list", "iam:org:list"],
                        ),
                    )
                ).encode(),
            )
        if self.path.startswith("/apps/askdata/"):
            p = (dist / (self.path[14:] or "index.html")).resolve()
            if p.is_relative_to(dist) and p.is_file():
                return self.reply(
                    200,
                    p.read_bytes(),
                    {".js": "text/javascript", ".css": "text/css"}.get(
                        p.suffix,
                        mimetypes.guess_type(str(p))[0] or "application/octet-stream",
                    ),
                )
        if self.path == "/healthz" or self.path.startswith("/api/askdata/"):
            if self.command == "POST" and self.headers.get("Origin") != origin:
                return self.reply(403, b"{}")
            c = HTTPConnection("127.0.0.1", 21331, timeout=12)
            try:
                c.request(
                    self.command,
                    self.path.removeprefix("/api/askdata"),
                    self.rfile.read(int(self.headers.get("Content-Length", 0))),
                    {
                        "Origin": origin,
                        "Content-Type": "application/json",
                        "X-Askdata": self.headers.get("X-Askdata", ""),
                        "Cookie": "STAFFOS_SID=test",
                        "X-Platform-Session-Id": "test",
                        "X-Platform-Tenant-Id": str(self.platform_tenant),
                        "X-Platform-User-Id": "2001",
                    },
                )
                r = c.getresponse()
                return self.reply(r.status, r.read())
            except OSError:
                return self.reply(503, b"{}")
            finally:
                c.close()
        self.reply(404, b"{}")

    do_POST = do_GET


if __name__ == "__main__":
    env = {
        k: v
        for k, v in os.environ.items()
        if not k.upper().startswith(("ASK_", "SPRING_"))
    }
    server = LocalServer(("127.0.0.1", 21332), Gateway)
    app = subprocess.Popen(
        [
            "java",
            "-jar",
            str(root / "target/staffos-askdata.jar"),
            "--server.address=127.0.0.1",
            "--server.port=21331",
            "--spring.datasource.url=jdbc:h2:mem:qa;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "--spring.datasource.username=sa",
            "--ask.gateway=" + origin,
            "--ask.origin=" + origin,
            "--ask.steward=0:2001",
            "--ask.connections=" + str(config),
        ],
        env=env,
        cwd=root / "target",
    )
    try:
        server.serve_forever()
    finally:
        app.terminate()
