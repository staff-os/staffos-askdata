# StaffOS AskData · 智能问数

在 StaffOS 中接入数据、维护业务词典与指标、按权限问数和查看交互看板。产品键为 `askdata`。服务端使用 Java 17 和 Spring Boot，前端使用 Vue 3、TypeScript 和 Vite。

## 运行与测试

准备 JDK 17、Maven、Node.js 22、Python 3.12 和 Chromium。推荐使用单独的 Python 虚拟环境。

```sh
python -m pip install -r quality/requirements.txt -r requirements.txt
npm ci --prefix console
cd console
npx playwright install --with-deps chromium
cd ..
python quality/check.py
```

检查清单与 API、Java 格式与静态规则、单元测试、覆盖率、前端静态检查、浏览器端到端用例和本地租户隔离。验证通过后会生成 `target/staffos-askdata.jar`、`console/dist` 和 `target/checks.json`。

### 本地体验

构建完成后执行 `python quality/local_gateway.py`。打开 [本地工作区](http://127.0.0.1:21332/workspace/askdata)。回环网关使用模拟身份和临时数据库，仅供本机调试。可以从「数据连接」上传合成文件或参考 `console/e2e` 内的操作流程。结束时用 Ctrl+C 停止。

### 对接 StaffOS

通过 `manifest.yaml` 注册产品和权限，前端部署到 `/apps/askdata/`，接口通过同源网关 `/api/askdata/` 访问。提前准备 StaffOS 网关和独立元数据库。使用 `deploy/Dockerfile` 构建 Java 服务。部署样例见 `deploy/pilot.yaml` 和 `deploy/askdata.conf`。在隔离环境中，`python deploy/bootstrap.py` 会生成测试用数据库配置与初始化脚本，运行前先核对挂载路径和环境变量。按实际部署填写 ASK_ORIGIN、ASK_GATEWAY、管理账号、数据库连接与可选模型配置。不要把任何真实凭据提交到版本库。

## 了解功能

- [数据连接](docs/数据连接中心设计.md)和[数据集建模](docs/通用数据集设计.md)
- [业务语义](docs/业务语义中心设计.md)、[词典同题对比](docs/词典同题对比.md)和[指标管理](docs/指标管理中心设计.md)与[逐期合计平均](docs/逐期合计平均.md)
- [数据权限](docs/数据权限中心设计.md)与[双人权限对照](docs/双人权限对照.md)、[智能问数](docs/智能问数设计.md)和[BI 看板](docs/BI看板设计.md)

`docs/source-example` 为合成样例。`tests/fixtures` 仅用于校验器回归，不具备上线验收效力。根目录 Python 示例保留供早期原型回归，产品入口以 Java 服务和 console 为准。公开源码不包含特定环境的运行记录、现场部署脚本、服务器配置及验收签收材料。
