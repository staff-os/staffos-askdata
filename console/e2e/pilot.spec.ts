import { expect, test } from "@playwright/test";
import { readFileSync, mkdirSync } from "node:fs";
import AxeBuilder from "@axe-core/playwright";
const live = !!process.env.ASK_E2E_PORTAL;
const disposable =
  !live || process.env.ASK_E2E_PORTAL === "http://127.0.0.1:21370";
test("P0 销售数据接入、失败保护、问数追问、看板联动", async ({ page }) => {
  if (live) test.setTimeout(210000);
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));
  if (live) {
    if (!process.env.ASK_E2E_USER || !process.env.ASK_E2E_PASSWORD)
      throw Error("请配置验收账号");
    await page.goto("/auth/login?redirect=/");
    await page.locator("#username").fill(process.env.ASK_E2E_USER);
    await page.locator("#password").fill(process.env.ASK_E2E_PASSWORD);
    await page.locator("button[type=submit]").click();
    await page.waitForURL(process.env.ASK_E2E_PORTAL + "/");
  }
  const directHost =
    disposable && live ? process.env.ASK_E2E_DIRECT_HOST : undefined;
  let directoryReads = 0;
  if (!live) {
    page.on("response", (response) => {
      if (response.url().endsWith("/api/askdata/sources") && response.ok())
        directoryReads++;
    });
    await page.route(
      "**/api/askdata/catalog",
      (route) =>
        route.fulfill({ status: 403, json: { detail: "没有数据权限" } }),
      { times: 1 },
    );
  }
  await page.goto("/workspace/askdata");
  const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
  const button = (name: string) =>
    root.getByRole("button", { name, exact: true });
  const ready = async () => {
    await expect(root.locator(".progress")).toHaveCount(0);
  };
  const shot = async (name: string) => {
    mkdirSync("test-results/proof", { recursive: true });
    const frame = page.locator('iframe[src*="/apps/askdata"]').first();
    const h = await root.locator(".shell").evaluate((e) => e.scrollHeight);
    const previous = await frame.evaluate((iframe) => iframe.style.height);
    try {
      await frame.evaluate(
        (iframe, height) => (iframe.style.height = height + "px"),
        h,
      );
      await root
        .locator(".shell")
        .screenshot({ path: "test-results/proof/" + name + ".png" });
    } finally {
      await frame.evaluate(
        (iframe, height) => (iframe.style.height = height),
        previous,
      );
    }
  };
  if (!live) {
    await expect(root.getByRole("alert")).toContainText("没有数据权限");
    await expect(root.getByText("尚未发布数据")).toHaveCount(0);
    await button("重试").click();
    await expect(root.getByText("尚未发布数据")).toBeVisible();
    await expect(root.getByRole("alert")).toHaveCount(0);
    await expect(button("数据连接")).toHaveAttribute("aria-current", "page");
    await ready();
    await expect
      .poll(() => directoryReads, {
        timeout: 2000,
        message: "进入数据连接后应自动读取一次目录",
      })
      .toBe(1);
  }
  await button("数据连接").click();
  const sources = live ? ["csv", "sales-pg", "sales-my"] : ["csv"];
  for (const ref of sources) {
    await test.step("接入 " + ref, async () => {
      await ready();
      const title = {
        csv: "文件 · 销售流水",
        "sales-pg": "PostgreSQL · 销售流水",
        "sales-my": "MySQL · 销售流水",
      }[ref]!;
      if (await button(title).count()) {
        await button(title).last().click();
        await ready();
        await button("编辑与接入").click();
      } else {
        await button("新建连接").click();
        await shot("types");
        await button(
          ref === "csv"
            ? "CSV 文件"
            : ref === "sales-pg"
              ? "PostgreSQL"
              : "MySQL",
        ).click();
      }
      await root.getByLabel("连接名称").fill(title);
      if (ref !== "csv") {
        if (!directHost) {
          if (
            (await button("直接配置").getAttribute("aria-pressed")) === "true"
          )
            await button("已有引用").click();
          await root.getByLabel("数据来源").selectOption(ref);
        } else {
          const pg = ref === "sales-pg";
          await expect(button("直接配置")).toHaveAttribute(
            "aria-pressed",
            "true",
          );
          await expect(root.getByLabel("端口")).toHaveValue(
            pg ? "5432" : "3306",
          );
          if (pg)
            await expect(root.getByLabel("模式（Schema）")).toHaveValue(
              "public",
            );
          await button("已有引用").click();
          await root.getByLabel("数据来源").selectOption(ref);
          await button("测试连接").click();
          await expect(root.getByText("可读取 · 8 个字段")).toBeVisible();
          await ready();
          await button("直接配置").click();
          await root
            .getByLabel("服务器地址")
            .fill(pg ? "probe-db" : directHost);
          await root
            .getByLabel("数据库名称")
            .fill(pg ? "askqa_probe" : "sales");
          await root.getByLabel("用户名").fill("reader");
          const secret = root.getByLabel("密码", { exact: true });
          await expect(secret).toHaveAttribute("type", "password");
          await expect(button("测试连接")).toBeDisabled();
          if (pg) {
            await secret.fill("test-invalid");
            await button("测试连接").click();
            await expect(root.getByRole("alert")).toContainText("认证失败");
            await ready();
          }
          await secret.fill(
            (pg
              ? process.env.ASK_E2E_PG_PASSWORD
              : process.env.ASK_E2E_MY_PASSWORD)!,
          );
        }
      }
      if (ref === "csv") {
        if (!live) {
          await root.locator("input[type=file]").setInputFiles({
            name: "bad.csv",
            mimeType: "text/csv",
            buffer: Buffer.from("a,b\n1,2\n3"),
          });
          await ready();
          await expect(root.getByRole("alert")).toContainText("表头为 2 列");
          await expect(button("测试连接")).toBeDisabled();
          await ready();
        }
        const csv = readFileSync(
          "../docs/source-example/events.csv",
          "utf8",
        ).replace(/^1,/gm, "0,");
        await root.locator("input[type=file]").setInputFiles({
          name: "events.csv",
          mimeType: "text/csv",
          buffer: Buffer.from(csv),
        });
      }
      await ready();
      await button("测试连接").click();
      if (directHost && ref !== "csv") {
        const picker = root.getByLabel("表或视图", { exact: true });
        await expect(root.getByText("连接成功 · 1 个可见对象")).toBeVisible();
        await ready();
        await picker.selectOption("sales_view");
        await button("查看字段").click();
        await expect(root.getByText("销售流水同名字段 8 / 8")).toBeVisible();
        await root
          .getByRole("dialog")
          .getByRole("button", { name: "取消", exact: true })
          .click();
        await expect(picker).toHaveValue("sales_view");
        if (ref === "sales-pg") {
          await root.getByLabel("端口").fill("65432");
          await expect(picker).toBeDisabled();
          await expect(button("保存连接")).toBeDisabled();
          await button("测试连接").click();
          await expect(root.getByRole("alert")).toContainText("网络授权范围");
          await ready();
          await root.getByLabel("端口").fill("5432");
          await button("测试连接").click();
          await expect(picker).toHaveValue("sales_view");
        }
      } else await expect(root.getByText("可读取 · 8 个字段")).toBeVisible();
      await ready();
      await shot("config-" + ref);
      if (directHost && ref !== "csv") {
        await button("保存连接").click();
        await expect(button(title)).toBeVisible();
        await ready();
        await button(title).click();
        await ready();
        await button("编辑与接入").click();
        await expect(root.getByLabel("服务器地址")).toHaveValue(
          ref === "sales-pg" ? "probe-db" : directHost,
        );
        await expect(root.getByLabel("密码", { exact: true })).toHaveValue("");
        await button("测试连接").click();
        await expect(root.getByLabel("表或视图", { exact: true })).toHaveValue(
          "sales_view",
        );
        await ready();
        await shot("edit-" + ref);
      }
      await button("保存并探查字段").click();
      await expect(root.getByText(/销售流水 · 字段映射/)).toBeVisible();
      await ready();
      const next = button("下一步，独立对账");
      await root.getByLabel("租户来源列").selectOption("cents");
      await expect(next).toBeDisabled();
      await expect(root.getByText("重复使用")).toHaveCount(2);
      await button("恢复自动匹配").click();
      await expect(next).toBeEnabled();
      if (disposable) {
        await root.getByLabel("状态来源列").selectOption("");
        await button("保存映射草稿").click();
        await expect(root.getByText(/草稿已保存，可返回/)).toBeVisible();
        await ready();
        await button("返回连接列表").click();
        await expect(root.getByText("有映射草稿")).toBeVisible();
        await button(title).last().click();
        await ready();
        await expect(root.getByText(/映射草稿 · 7/)).toBeVisible();
        await button("继续映射").click();
        if (ref === "csv") {
          await root.locator("input[type=file]").setInputFiles({
            name: "events.csv",
            mimeType: "text/csv",
            buffer: Buffer.from(
              readFileSync("../docs/source-example/events.csv", "utf8").replace(
                /^1,/gm,
                "0,",
              ),
            ),
          });
        }
        await ready();
        await button("测试连接").click();
        await ready();
        await button("保存并探查字段").click();
        await ready();
        await button("载入草稿").click();
        await button("替换并载入草稿").click();
        await expect(root.getByLabel("状态来源列")).toHaveValue("");
        await expect(next).toBeDisabled();
        await button("仅看待处理 (1)").click();
        await expect(root.locator(".field-plan tbody tr")).toHaveCount(1);
        await shot("resume-" + ref);
        await button("应用 1 项建议").click();
        await button("查看全部字段").click();
        await expect(next).toBeEnabled();
        await button("保存映射草稿").click();
        await expect(root.getByText(/已存 8 项/)).toBeVisible();
        await ready();
      }
      await button("脱敏预览").click();
      await expect(root.getByText(/8 行 · 脱敏预览前/)).toBeVisible();
      await expect(
        root.getByRole("cell", { name: "***", exact: true }),
      ).toHaveCount(40);
      await ready();
      await shot("mapping");
      await next.click();
      await root.getByLabel("批次编号").fill("sales-20261214-" + ref);
      await root.getByLabel("截止周一").fill("2026-12-13");
      await expect(button("校验并对账")).toBeDisabled();
      await root.getByLabel("截止周一").fill("2026-12-14");
      for (const [name, a, b] of [
        ["笔数", "4", "4"],
        ["实收（分）", "105000000", "90000000"],
        ["退款（分）", "5000000", "10000000"],
      ]) {
        const pair = root.getByLabel(name, { exact: true });
        await expect(pair.first()).toHaveValue("");
        await pair.first().fill(a);
        await pair.last().fill(b);
      }
      await shot("controls");
      if (ref === "csv") {
        const paid = root.getByLabel("实收（分）").first();
        await paid.fill("104999999");
        await button("校验并对账").click();
        await expect(root.getByRole("alert")).toContainText("控制数不符");
        await ready();
        await paid.fill("105000000");
      }
      await button("校验并对账").click();
      await expect(root.getByText("两期对账通过")).toBeVisible();
      await ready();
      await shot(ref);
      if (disposable && ref === "csv") {
        await button("稍后发布").click();
        await ready();
        await expect(
          root.locator("tbody").getByText("待发布", { exact: true }),
        ).toBeVisible();
        await button(title).last().click();
        await ready();
        await shot("pending");
        await button("查看对账单").click();
        await expect(
          root.getByRole("heading", { name: "复核对账单" }),
        ).toBeVisible();
        await expect(root.getByText("两期对账通过")).toBeVisible();
      }
      await button("发布数据集").click();
      await expect(root.getByText("数据集已发布")).toBeVisible();
      await ready();
      await button("数据连接").click();
      if (disposable) await expect(root.getByText("有映射草稿")).toHaveCount(0);
      await shot("directory");
      if (live)
        await page.screenshot({ path: "test-results/proof/portal.png" });
      await root.getByLabel("搜索连接").fill("no-match-123");
      await expect(root.getByText("没有匹配的连接")).toBeVisible();
      await button("清空筛选").click();
      await root
        .getByLabel("连接类型")
        .selectOption(
          ref === "csv" ? "csv" : ref === "sales-pg" ? "postgres" : "mysql",
        );
      await button(title).last().click();
      await ready();
      await expect(button("删除")).toHaveCount(0);
      await expect(
        root.getByRole("cell", { name: "cents", exact: true }),
      ).toHaveCount(1);
      if (ref !== "csv") {
        await button("重新探查").click();
        await expect(root.getByText("实时探查")).toBeVisible();
        await ready();
        await shot("schema");
      }
      await button("运行记录").click();
      await expect(root.getByText("发布成功").first()).toBeVisible();
      await shot("log");
      await button("发布版本").click();
      await expect(root.getByText("使用中", { exact: true })).toBeVisible();
      await button("返回连接列表").click();
      await button("重置").click();
      if (disposable && ref === "sales-my") {
        await test.step("回退到 PostgreSQL，再恢复 MySQL 供数", async () => {
          for (const [connection, batch] of [
            ["PostgreSQL · 销售流水", "sales-20261214-sales-pg"],
            [title, "sales-20261214-sales-my"],
          ]) {
            await button(connection).last().click();
            await ready();
            await button("发布版本").click();
            await button("回退至此版").click();
            await expect(root.getByRole("dialog")).toContainText(batch);
            await button("确认回退").click();
            await expect(root.locator(".dc-current")).toContainText(batch);
            await ready();
            if (batch.endsWith("-pg")) await shot("rollback");
          }
        });
      }
      if (disposable && ref === "csv") {
        await test.step("独立保存，编辑，暂停，恢复及删除未发布连接", async () => {
          await button("新建连接").click();
          await button("CSV 文件").click();
          await root.getByLabel("连接名称").fill("待核对的退款");
          const bytes = readFileSync(
            "../docs/source-example/events.csv",
            "utf8",
          ).replace(/^1,/gm, "0,");
          const upload = () =>
            root.locator("input[type=file]").setInputFiles({
              name: "test.csv",
              mimeType: "text/csv",
              buffer: Buffer.from(bytes),
            });
          await root.locator("input[type=file]").setInputFiles({
            name: "售后.csv",
            mimeType: "text/csv",
            buffer: Buffer.from(
              bytes.replace(
                "tenant,event_id,day,region,channel,kind,cents,state",
                "租户编号,交易流水号,入账日期,销售区域,渠道,收退类型,金额（分）,交易状态",
              ),
            ),
          });
          await ready();
          await button("保存并探查字段").click();
          await ready();
          await expect(button("应用 8 项建议")).toBeVisible();
          await shot("suggest");
          if (!live) {
            const size = page.viewportSize()!;
            await page.setViewportSize({ width: 390, height: 844 });
            await expect(root.locator(".field-plan")).toBeVisible();
            expect(
              await root
                .locator(".field-plan")
                .evaluate((el) => el.scrollWidth <= el.clientWidth + 1),
            ).toBe(true);
            await shot("suggest-mobile");
            await page.setViewportSize(size);
          }
          await button("应用 8 项建议").click();
          await expect(root.getByLabel("金额（分）来源列")).toHaveValue(
            "金额（分）",
          );
          await expect(next).toBeEnabled();
          await button("保存映射草稿").click();
          await ready();
          await shot("saved-mapping");
          await button("返回连接列表").click();
          await expect(button("待核对的退款")).toBeVisible();
          await button("待核对的退款").click();
          await ready();
          await button("编辑与接入").click();
          await expect(button("保存连接")).toBeDisabled();
          await root.getByLabel("连接名称").fill("售后退款核对");
          await upload();
          await ready();
          await button("保存连接").click();
          await expect(button("售后退款核对")).toBeVisible();
          await button("售后退款核对").click();
          await ready();
          await button("暂停").click();
          await button("暂停连接").click();
          await expect(button("恢复")).toBeVisible();
          await ready();
          await root.getByLabel("连接状态").selectOption({ label: "已暂停" });
          await expect(root.locator(".dc-directory tbody tr")).toHaveCount(1);
          await button("恢复").click();
          await button("恢复连接").click();
          await ready();
          await button("重置").click();
          await button("售后退款核对").click();
          await ready();
          await button("删除").click();
          await button("取消").click();
          await button("删除").click();
          await button("删除连接").click();
          await ready();
          await expect(button("售后退款核对")).toHaveCount(0);
        });
      }
      if (!live) {
        await root.getByRole("button", { name: "收起导航" }).click();
        await expect(button("数据连接")).toBeVisible();
        await root.getByRole("button", { name: "展开导航" }).click();
        const scan = await new AxeBuilder({ page })
          .withTags(["wcag2a", "wcag2aa"])
          .analyze();
        expect(
          scan.violations
            .filter((x) => ["serious", "critical"].includes(x.impact || ""))
            .map((x) => [x.id, x.nodes[0].html]),
        ).toEqual([]);
        await page.setViewportSize({ width: 390, height: 844 });
        expect(
          await root
            .locator("body")
            .evaluate((b) => b.scrollWidth <= b.clientWidth),
        ).toBe(true);
        await shot("mobile");
        await page.setViewportSize({ width: 1536, height: 1000 });
      }
      await button("前往问数").click();
      await button("最近完整周净销售额按区域拆分").click();
      await expect(root.getByTestId("total")).toHaveText("80 万元");
      await expect(root.getByText(/环比 -20%/)).toBeVisible();
      await ready();
      if (ref !== sources.at(-1)) await button("数据连接").click();
    });
  }
  await shot("total");
  await root.getByText("查询依据与反馈").click();
  const basis = root.getByRole("dialog");
  await expect(basis).toContainText("net@1");
  await expect(basis).toContainText("800,000 元");
  await expect(basis).toContainText("1,000,000 元");
  await expect(basis).toContainText("证据编号");
  await expect(button("提交反馈")).toBeDisabled();
  await root.getByLabel("结果反馈").selectOption("符合预期");
  if (!live) {
    await page.route(
      "**/api/askdata/feedback",
      (route) =>
        route.fulfill({
          status: 409,
          json: { detail: "追问已失效，请重新提问" },
        }),
      { times: 1 },
    );
    await button("提交反馈").click();
    await expect(basis.getByRole("alert")).toContainText("请重新提问");
    await expect(button("提交反馈")).toBeEnabled();
  }
  await button("提交反馈").click();
  await expect(basis.getByText("反馈已记录")).toBeVisible();
  await expect(basis).toContainText(/符合预期 · 回执编号 [a-z0-9-]{16,}/);
  await expect(button("提交反馈")).toHaveCount(0);
  expect(await basis.evaluate((el) => el.clientHeight)).toBeGreaterThan(620);
  await basis.screenshot({ path: "test-results/proof/feedback.png" });
  await button("关闭查询依据").click();
  await expect(button("查询依据与反馈")).toBeFocused();
  await ready();
  const board = "销售对比 · " + Date.now();
  await root.getByLabel("组件布局").selectOption("side");
  await root.getByLabel("看板名称").fill(board);
  await root.getByLabel("租户内共享").check();
  await button("保存到看板").click();
  await expect(root.getByText("看板已保存")).toBeVisible();
  await ready();
  await button("只看华东").click();
  await expect(root.getByTestId("total")).toHaveText("35 万元");
  await ready();
  await button("查询依据与反馈").click();
  await expect(root.getByLabel("结果反馈")).toHaveValue("");
  await expect(basis).not.toContainText("回执编号");
  await page.keyboard.press("Escape");
  await button("只看线上").click();
  await expect(root.getByTestId("total")).toHaveText("25 万元");
  await ready();
  if (!live) {
    const draft = root.getByLabel("输入问题");
    await draft.fill("不要覆盖这个问题");
    await button("最近查询").click();
    const recent = root.getByRole("dialog", { name: "最近查询" });
    await expect(
      recent.locator(".recent-entries button").first(),
    ).toBeVisible();
    expect(
      await recent
        .locator(".recent-entries")
        .evaluate((el) =>
          Array.from(el.children).every(
            (row) => row.clientWidth >= el.clientWidth - 2,
          ),
        ),
    ).toBe(true);
    await recent.getByLabel("搜索销售历史").fill("华东 · 线上");
    await expect(recent.locator(".recent-detail")).toContainText("净销售额");
    await button("重新计算").click();
    const replace = root.getByRole("dialog", { name: "替换未发送的问题" });
    await expect(
      replace.getByRole("button", { name: "取消", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("Tab");
    await expect(
      replace.getByRole("button", { name: "关闭并取消" }),
    ).toBeFocused();
    await page.keyboard.press("Shift+Tab");
    await expect(
      replace.getByRole("button", { name: "取消", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(recent.getByLabel("搜索销售历史")).toHaveValue("华东 · 线上");
    await expect(button("重新计算")).toBeFocused();
    await expect(draft).toHaveValue("不要覆盖这个问题");
    await button("重新计算").click();
    await replace.getByRole("button", { name: "替换并恢复" }).click();
    await expect(root.getByTestId("total")).toHaveText("25 万元");
    await ready();
    await expect(root.locator(".trail button").last()).toContainText(
      "华东 · 线上",
    );
    await root.getByLabel("输入问题").fill("只看线下");
    await button("查询 ↑").click();
    await ready();
    await expect(root.getByTestId("total")).toHaveText("10 万元");
    await root.getByRole("button", { name: /新问题/ }).click();
    await button("最近完整周净销售额按区域拆分").click();
    await ready();
    await root.getByLabel("输入问题").fill("保留待发送的问题");
    await button("下钻 华东").click();
    await expect(root.getByTestId("total")).toHaveText("35 万元");
    await expect(root.getByLabel("修改分组")).toHaveValue("channel");
    await button("下钻 线上").press("Enter");
    await expect(root.getByTestId("total")).toHaveText("25 万元");
    await expect(root.locator(".drill-link")).toHaveCount(0);
    await expect(root.locator(".answer-scope")).toContainText("图表下钻");
    await button("返回上一步").click();
    await expect(root.getByTestId("total")).toHaveText("35 万元");
    await expect(root.getByLabel("输入问题")).toHaveValue("保留待发送的问题");
    await button("下钻 线下").click();
    await expect(root.getByTestId("total")).toHaveText("10 万元");
    await ready();
  }
  await button("BI 看板").click();
  await expect(button(board)).toBeVisible();
  await ready();
  await button(board).click();
  await ready();
  await button("华东").click();
  await expect(root.getByTestId("total")).toHaveText("35 万元");
  await ready();
  await button("线上").click();
  await expect(root.getByTestId("total")).toHaveText("25 万元");
  await ready();
  await shot("board");
  await button("撤销联动").click();
  await ready();
  await expect(root.getByTestId("total")).toHaveText("35 万元");
  await button("重做联动").click();
  await ready();
  await expect(root.getByTestId("total")).toHaveText("25 万元");
  await button("按当前筛选追问").click();
  await ready();
  await expect(root.getByTestId("total")).toHaveText("25 万元");
  await button("返回看板").click();
  await ready();
  await button("返回区域汇总").click();
  await ready();
  await expect(root.getByTestId("total")).toHaveText("35 万元");
  await root.getByLabel("看板区域").selectOption("华北");
  await ready();
  await expect(root.getByTestId("total")).toHaveText("45 万元");
  await root.getByLabel("看板渠道").selectOption("线上");
  await ready();
  await expect(
    root.getByText("当前筛选范围没有流水", { exact: false }),
  ).toBeVisible();
  await button("清除联动").click();
  await expect(root.getByTestId("total")).toHaveText("80 万元");
  await ready();
  await button("返回原问题").click();
  await expect(root.getByTestId("total")).toHaveText("80 万元");
  await ready();
  const askAgain = async (text: string) => {
    await root.getByLabel("输入问题").fill(text);
    await button("查询 ↑").click();
    await ready();
  };
  await askAgain("按月");
  await expect(
    root.locator("table").getByText("2026-11", { exact: true }),
  ).toBeVisible();
  await expect(
    root.locator("table").getByText("2026-12", { exact: true }),
  ).toBeVisible();
  await expect(
    root.locator("svg").getByText("2026-11", { exact: true }),
  ).toBeVisible();
  await shot("month");
  await askAgain("按区域和渠道");
  await expect(
    root.locator("table").getByText("华东 · 线上", { exact: true }),
  ).toBeVisible();
  await askAgain("只看线上");
  await expect(root.getByTestId("total")).toHaveText("25 万元");
  await button("按区域和渠道 ›").click();
  await expect(root.getByTestId("total")).toHaveText("80 万元");
  await ready();
  await shot("both");
  await root.getByLabel("修改区域").selectOption("华东");
  await expect(root.getByTestId("total")).toHaveText("35 万元");
  await ready();
  await root.getByLabel("修改渠道").selectOption("线上");
  await expect(root.getByTestId("total")).toHaveText("25 万元");
  await ready();
  await root.getByLabel("修改渠道").selectOption("");
  await expect(root.getByTestId("total")).toHaveText("35 万元");
  await ready();
  await expect(root.getByLabel("修改区域")).toHaveValue("华东");
  await expect(root.getByLabel("修改分组")).toHaveValue("both");
  await button("线上 ›").click();
  await expect(root.getByTestId("total")).toHaveText("25 万元");
  await ready();
  await expect(root.getByLabel("修改渠道")).toHaveValue("线上");
  await button("智能问数").click();
  await button("销售额是多少").click();
  await expect(root.getByText(/请明确指标/)).toBeVisible();
  await ready();
  if (disposable) {
    await test.step("销售语义词典、歧义澄清、草稿试算与改动失效", async () => {
      await button("业务语义").click();
      const ask = root.getByLabel("验证问法");
      await ask.fill("上周销售额");
      await button("验证问法").click();
      await expect(root.locator(".tm-result")).toContainText("请明确指标");
      await ready();
      await shot("terms");
      await button("新建术语").click();
      for (const [label, value] of Object.entries({
        术语名称: "门店业绩",
        术语编码: "store_net",
        业务域: "经营/门店",
        责任人: "零售运营",
        同义词: "门店净收入",
        业务定义: "线下成功收款扣减退款",
        示例问法: "上周门店业绩是多少",
        反例: "线上成交额",
      })) {
        await root.locator(".tm-editor").getByLabel(label).fill(value);
      }
      await root.getByLabel("生效条件").selectOption("线下");
      await button("试算并检查重名").click();
      await expect(root.locator(".tm-trial")).toContainText("550,000 元");
      await ready();
      await shot("term-preview");
      await root.getByLabel("生效条件").selectOption("线上");
      await expect(button("提交复核")).toBeDisabled();
      await button("保存草稿").click();
      await expect(button("继续编辑")).toBeVisible();
      await ready();
      await button("继续编辑").click();
      await expect(root.getByLabel("生效条件")).toHaveValue("线上");
      await button("返回术语目录").click();
      await button("删除草稿").click();
      await button("确认删除").click();
      await expect(root.locator(".tm-empty")).toContainText("暂无草稿");
      await ready();
    });
  }
  await button("指标管理").click();
  await ready();
  await expect(root.locator(".mx-table")).toContainText("净销售额");
  await shot("metric-list");
  await button("使用退款率样例").click();
  await button("预览计算").click();
  await expect(root.getByTestId("formula-preview")).toContainText(
    "本期 11.11 %",
  );
  await ready();
  await shot("formula");
  await root.getByLabel("生效条件").selectOption("线上");
  await expect(root.getByTestId("formula-preview")).toHaveCount(0);
  await button("预览计算").click();
  await expect(root.getByTestId("formula-preview")).toContainText(
    "本期 28.57 %",
  );
  await ready();
  await root.getByLabel("生效条件").selectOption("");
  await button("指标目录").click();
  await button("数据权限").click();
  await ready();
  if (!live) {
    await button("权限排查").click();
    await button("选择人员").click();
    await root.getByLabel("搜索授权候选").fill("817233");
    await button("查找候选").click();
    await root
      .locator(".subject-results button")
      .filter({ hasText: "817233" })
      .click();
    await expect(root.locator(".conclusion")).toContainText("尚未配置数据授权");
    await root.getByLabel("销售区域").selectOption("华东");
    await expect(root.locator(".conclusion")).toHaveCount(0);
    await button("核验权限").click();
    await expect(root.locator(".conclusion")).toContainText("数据范围受限");
    await button("授权列表").click();
    await ready();
  }
  await button("新增授权").click();
  if (await button("选择人员").count()) {
    await button("选择人员").click();
    await root.getByLabel("搜索授权候选").fill("817233");
    await button("查找候选").click();
    await root
      .locator(".subject-results button")
      .filter({ hasText: "817233" })
      .click();
    await expect(root.locator(".subject-identity")).toContainText("顾晓");
  } else {
    await root.getByLabel("StaffOS 编号").fill("817233");
  }
  await root.getByLabel("华东", { exact: true }).check();
  await root.getByLabel("允许的业务域").fill("经营,财务/结算");
  await expect(root.locator(".gv-diff")).toContainText("经营、财务/结算");
  await button("预览生效范围").click();
  await expect(root.locator(".gv-effective")).toContainText("华东");
  await ready();
  await shot("permission-preview");
  await root.getByLabel("最少分组笔数").fill("5");
  await expect(button("应用授权")).toBeDisabled();
  await button("授权列表").click();
  await button("放弃修改并离开").click();
  await button("审计记录").click();
  await ready();
  await root.getByLabel("审计搜索").fill("/feedback");
  await button("查询审计").click();
  await ready();
  await shot("audit");
  await expect(
    root.getByRole("cell", { name: "/feedback", exact: true }).first(),
  ).toBeVisible();
  await button("智能问数").click();
  await ready();
  if (!live) {
    const scan = await new AxeBuilder({ page })
      .withTags(["wcag2a", "wcag2aa"])
      .analyze();
    expect(
      scan.violations
        .filter((x) => ["serious", "critical"].includes(x.impact || ""))
        .map((x) => x.id),
    ).toEqual([]);
  }
  await test.step("两个指标联动、调整版本、从组件继续提问", async () => {
    await askAgain("净额按区域");
    await button("加入组合").click();
    await askAgain("实收按区域");
    await root.getByLabel("展示方式").selectOption("line");
    await button("加入组合").click();
    const title = "收款与净额 · " + Date.now();
    await root.getByLabel("组合看板名称").fill(title);
    await button("保存组合看板").click();
    await expect(root.getByText("组合看板已保存")).toBeVisible();
    await ready();
    await button("BI 看板").click();
    await expect(button(title)).toBeVisible();
    await ready();
    await button(title).click();
    await ready();
    const totals = root.getByTestId("total");
    const panels = root.getByTestId("panel");
    await expect(totals).toHaveText(["80 万元", "90 万元"]);
    await panels.first().getByRole("button", { name: "华东" }).click();
    await ready();
    await expect(totals).toHaveText(["35 万元", "45 万元"]);
    await shot("combined");
    for (const [i, metric, total] of [
      [0, "net@1", "350,000 元"],
      [1, "paid@1", "450,000 元"],
    ] as const) {
      const component = panels.nth(i);
      await component
        .getByRole("button", { name: "查询依据", exact: true })
        .click();
      await expect(basis).toContainText(metric);
      await expect(basis).toContainText(total);
      await expect(basis).toContainText("华东");
      await expect(basis).toContainText("看板快照");
      await expect(basis.getByLabel("结果反馈")).toHaveCount(0);
      await basis.screenshot({
        path: "test-results/proof/basis-board-" + i + ".png",
      });
      await page.keyboard.press("Escape");
    }
    await panels.first().getByRole("button", { name: "继续追问" }).click();
    await ready();
    await expect(totals).toHaveText("35 万元");
    await expect(root.getByLabel("修改区域")).toHaveValue("华东");
    await button("返回看板").click();
    await ready();
    await expect(totals).toHaveText(["35 万元", "45 万元"]);
    await panels.last().getByRole("button", { name: "线上" }).click();
    await ready();
    await expect(totals).toHaveText(["25 万元", "35 万元"]);
    await button("清除联动").click();
    await ready();
    await expect(totals).toHaveText(["80 万元", "90 万元"]);
    await button("编辑新版本").click();
    await button("上移").last().click();
    await button("保存组合看板").click();
    await ready();
    await expect(button(title + " · v2")).toBeVisible();
    await root.getByLabel("搜索看板").fill(title);
    await expect(root.locator(".bd-list button")).toHaveCount(1);
    await root.getByLabel("查看看板版本").selectOption({ index: 1 });
    await ready();
    await expect(totals).toHaveText(["80 万元", "90 万元"]);
    await root.getByLabel("查看看板版本").selectOption({ index: 0 });
    await ready();
    await shot("board-versions");
    await expect(totals).toHaveText(["90 万元", "80 万元"]);
    await panels.last().getByRole("button", { name: "继续追问" }).click();
    await ready();
    await expect(totals).toHaveText("80 万元");
    await button("只看华东").click();
    await ready();
    await expect(totals).toHaveText("35 万元");
    await button("返回看板").click();
    await ready();
  });
  if (!live) {
    await test.step("已打开的组合看板被拒绝后清除数据，重试时重新获取授权", async () => {
      await expect(root.getByTestId("total")).toHaveText([
        "90 万元",
        "80 万元",
      ]);
      await page.route(
        "**/api/askdata/boards/render",
        (route) =>
          route.fulfill({
            status: 403,
            json: { detail: "没有数据权限" },
          }),
        { times: 1 },
      );
      await button("清除联动").click();
      await expect(root.getByRole("alert")).toContainText("权限");
      await expect(root.getByTestId("total")).toHaveCount(0);
      await expect(root.getByText(/收款与净额 · /)).toHaveCount(0, {
        timeout: 1000,
      });
      await expect(root.getByText("sales-20261214-csv")).toHaveCount(0, {
        timeout: 1000,
      });
      await expect(root.locator(".bd-index")).toHaveCount(0, {
        timeout: 1000,
      });
      await button("重试").click();
      await expect(button("智能问数")).toHaveAttribute("aria-current", "page");
      await expect(root.getByTestId("total")).toHaveCount(0);
      await button("BI 看板").click();
      await ready();
      await expect(root.getByTestId("total")).toHaveText([
        "90 万元",
        "80 万元",
      ]);
    });
  }
  await page.setViewportSize({ width: 390, height: 844 });
  expect(
    await root.locator("body").evaluate((b) => b.scrollWidth <= b.clientWidth),
  ).toBe(true);
  if (!live) {
    await test.step("看板会话到期，旧查数内容不应残留", async () => {
      await page.route(
        "**/api/askdata/boards/render",
        (route) =>
          route.fulfill({ status: 401, json: { detail: "登录已失效" } }),
        { times: 1 },
      );
      await button("清除联动").click();
      await expect(root.getByRole("alert")).toContainText("登录已失效");
      await expect(root.getByTestId("total")).toHaveCount(0);
      await expect(root.locator(".bd-index")).toHaveCount(0);
      await expect(root.locator("header small")).toHaveCount(0);
      await expect(button("重试")).toBeVisible();
    });
  }
  expect(errors).toEqual([]);
});
