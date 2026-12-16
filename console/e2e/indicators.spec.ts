import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("数据集指标 · 逐期合计平均、首末时点、维度去重计数、字段汇总、试算与修改失效、草稿和待审保护", async ({
    page,
  }) => {
    page.setDefaultTimeout(14000);
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const click = (name: string) =>
      root.getByRole("button", { name, exact: true }).click();
    const field = (name: string) => root.getByLabel(name, { exact: true });
    await click("数据连接");
    await click("新建连接");
    await click("CSV 文件");
    await root.getByLabel("连接名称").fill("指标样例");
    await field("上传 CSV").setInputFiles({
      name: "stock.csv",
      mimeType: "text/csv",
      buffer: Buffer.from(
        "tenant,shop,qty,day\n0,甲,3,2026-12-01\n0,乙,5,2026-12-02\n",
      ),
    });
    await click("保存并建数据集");
    await click("配置字段");
    for (const [col, role, label] of [
      ["shop", "text", "门店"],
      ["qty", "number", "件数"],
      ["day", "day", "盘点日"],
    ]) {
      await field("主表" + col + "角色").selectOption(role);
      await field("主表" + col + "显示名").fill(label);
    }
    await click("预览并核对");
    await field("源端行数").fill("2");
    await field("源端件数合计").fill("8");
    await click("确认发布");
    await click("数据集指标");
    await click("新建指标");
    await click("衍生指标");
    await expect(
      root.getByRole("button", { name: "业务范围添加条件组", exact: true }),
    ).toBeDisabled();
    await click("业务范围 · 或");
    await expect(
      root.getByRole("button", { name: "业务范围 · 或", exact: true }),
    ).toHaveAttribute("aria-pressed", "true");
    await click("基础指标");
    await expect(root.locator(".range")).toHaveCount(0);
    await field("指标名称").fill("门店备货量");
    await field("指标编码").fill("stock_qty");
    await field("业务分类").fill("仓储");
    await field("负责人").fill("运营");
    await field("业务定义").fill("按门店统计可用件数");
    await field("统计方法").selectOption("distinct");
    await expect(field("计数维度")).toHaveValue("门店");
    await expect(field("来源度量")).toHaveCount(0);
    await expect(field("单位")).toHaveValue("个");
    await click("试算指标");
    await expect(root.locator(".tally dd")).toHaveText([
      "2",
      "0",
      "2",
      "0",
      "2",
    ]);
    await expect(root.locator(".tally")).toContainText("各组去重数相加为 2");
    await expect(root.locator(".tally p strong").first()).toHaveCSS(
      "display",
      "inline",
    );
    await field("统计方法").selectOption("nonempty");
    await expect(root.locator(".parts")).toHaveCount(0);
    await click("试算指标");
    await expect(root.locator(".tally")).toContainText("按实际行数计算");
    await field("统计方法").selectOption("lastAt");
    await expect(field("取数时间字段")).toHaveValue("盘点日");
    await field("单位").fill("件");
    await field("试算分组").selectOption("门店");
    await click("试算指标");
    await expect(root.locator(".parts .value b")).toHaveText("5.00");
    await expect(root.locator(".moments")).toContainText("2026-12-02");
    await expect(root.locator(".parts tbody")).toContainText("取数时点无记录");
    await field("统计方法").selectOption("avgAt");
    await expect(root.locator(".parts")).toHaveCount(0);
    await click("试算指标");
    await expect(root.locator(".parts .value b")).toHaveText("4.00");
    await expect(root.locator(".mean b")).toHaveText(["8", "2", "0"]);
    await root.locator(".moments summary").click();
    await expect(
      root.locator(".period-list tbody tr td:last-child"),
    ).toHaveText(["3", "5"]);
    await expect(root.locator(".parts tbody tr").last()).toContainText(
      "按 1 期平均",
    );
    await field("统计方法").selectOption("firstAt");
    await expect(root.locator(".parts")).toHaveCount(0);
    await field("试算分组").selectOption("盘点日");
    await click("试算指标");
    await expect(root.locator(".parts .value b")).toHaveText("3.00");
    await expect(root.locator(".moments")).toContainText("逐期");
    await field("统计方法").selectOption("sum");
    await expect(field("取数时间字段")).toHaveCount(0);
    await expect(field("来源度量")).toHaveValue("件数");
    await field("单位").fill("件");
    await field("试算分组").selectOption("门店");
    await click("试算指标");
    await expect(root.locator(".parts .value b")).toHaveText("8.00");
    await expect(root.locator(".parts tbody tr")).toHaveCount(3);
    await field("指标同义词").fill("备货件数；门店备货量");
    await expect(root.locator(".parts")).toHaveCount(0);
    await expect(root.locator(".alias-input")).toContainText("重复");
    await click("移除同义词 门店备货量");
    await field("指标同义词").fill("备货件数，门店");
    await click("试算指标");
    await expect(root.getByRole("alert")).toContainText("与字段重名");
    await click("移除同义词 门店");
    await expect(root.locator(".alias-input")).toContainText(
      "按门店统计备货件数",
    );
    await click("试算指标");
    await expect(root.locator(".parts .value b")).toHaveText("8.00");
    await expect(root.locator(".impact")).toContainText("暂无生效版本");
    await expect(root.locator(".impact")).toContainText("暂无已发布或已排期");
    await field("生效时间").fill("2099-02-01T00:00");
    await expect(root.locator(".impact")).toHaveCount(0);
    await expect(root.locator(".parts")).toHaveCount(0);
    await field("失效时间").fill("2099-01-31T00:00");
    await click("试算指标");
    await expect(root.getByRole("alert")).toContainText(
      "失效时间必须晚于生效时间",
    );
    await field("失效时间").fill("2099-03-01T00:00");
    await field("小数位").selectOption("0");
    await expect(root.locator(".parts")).toHaveCount(0);
    await expect(root.getByRole("button", { name: "提交复核" })).toBeDisabled();
    await click("保存草稿");
    await click("继续编辑");
    await expect(field("指标名称")).toHaveValue("门店备货量");
    await expect(field("指标同义词")).toHaveValue("备货件数");
    await expect(field("失效时间")).toHaveValue("2099-03-01T00:00");
    await click("清除时间限制");
    await expect(field("生效时间")).toHaveValue("");
    await click("试算指标");
    await expect(root.locator(".parts .value b")).toHaveText("8");
    await click("提交复核");
    await expect(root.locator(".indicators .content")).toContainText(
      "等待其他人复核",
    );
    await expect(root.locator(".impact")).toContainText("送审快照");
    await field("搜索数据集指标").fill("备货件数");
    await expect(root.locator(".alias-list")).toContainText("备货件数");
    await click("数据集");
    await click("撤回");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "指标样例" }),
    ).toContainText("已撤回");
    await click("数据连接");
    await click("指标样例");
    await click("删除");
    await click("删除连接");
    await expect(root.getByRole("button", { name: "指标样例" })).toHaveCount(0);
  });
}
