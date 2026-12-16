import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("计算字段 · 插入引用、定位除零、核对计算结果、隐藏辅助列", async ({
    page,
  }) => {
    page.setDefaultTimeout(13000);
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const click = (name: string) =>
      root.getByRole("button", { name, exact: true }).click();
    const label = (name: string) => root.getByLabel(name, { exact: true });
    await click("新建连接");
    await click("CSV 文件");
    await root.getByLabel("连接名称").fill("盘点计价");
    await label("上传 CSV").setInputFiles({
      name: "valuation.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,shop,qty,price\n0,甲,0,2.5\n0,乙,4,5.1\n"),
    });
    await click("保存并建数据集");
    await click("配置字段");
    for (const [col, role, name] of [
      ["shop", "text", "门店"],
      ["qty", "number", "件数"],
      ["price", "input", "单价"],
    ]) {
      await label("主表" + col + "角色").selectOption(role);
      await label("主表" + col + "显示名").fill(name);
    }
    await click("计算字段");
    await click("新建计算字段");
    await label("计算字段名称").fill("金额");
    const box = label("计算表达式");
    await box.fill("NUMBER([单价])/");
    await click("引用件数");
    await expect(box).toHaveValue("NUMBER([单价])/[件数]");
    await click("试算全部");
    await expect(root.locator(".fx .warning")).toContainText("主表第 1 行");
    await box.fill("[件数]*NUMBER([单价])");
    await click("试算全部");
    await expect(root.locator(".fx .out")).toContainText("20.4");
    await box.fill("ROUND([件数]*NUMBER([单价]),2)");
    await expect(root.locator(".fx .out")).toHaveCount(0);
    await click("预览并核对");
    await label("源端行数").fill("2");
    await label("源端件数合计").fill("4");
    await label("源端金额合计").fill("20.40");
    await click("确认发布");
    await click("去问数");
    await expect(root.locator(".ds-controls")).not.toContainText("单价");
    await label("数据集问题").fill("按门店统计金额");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("20.4");
    await click("数据连接");
    await click("盘点计价");
    await click("暂停");
    await click("暂停连接");
    await click("盘点计价");
    await click("恢复");
    await click("恢复连接");
    await click("数据集");
    await click("更新版本");
    const reuse = root.getByRole("button", { name: "带入匹配配置" });
    await expect(reuse).toBeDisabled();
    await label("主表文件").setInputFiles({
      name: "renamed.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,shop,qty,cost\n0,甲,0,2.5\n0,乙,4,5.1\n"),
    });
    await expect(root.locator(".restore-source")).toContainText(
      "可带入 2 个字段",
    );
    await reuse.click();
    await click("配置字段");
    await expect(label("主表qty显示名")).toHaveValue("件数");
    await expect(root.locator(".repairs")).toContainText("公式引用 · 金额");
    await label("匹配新列单价").selectOption("remove");
    await click("预览并核对");
    await expect(root.locator(".fx .warning")).toContainText("找不到该字段");
    await click("撤销处理单价");
    await label("匹配新列单价").selectOption("col:cost");
    await click("预览并核对");
    await expect(root.locator(".mapping-review")).toContainText("cost");
    await label("源端行数").fill("2");
    await label("源端件数合计").fill("4");
    await label("源端金额合计").fill("20.4");
    await label("已核对缺失字段的匹配与移除").check();
    await expect(root.getByRole("button", { name: "确认发布" })).toBeDisabled();
    await expect(root.locator(".revision-review")).toContainText(
      "调整定义 · 单价",
    );
    await label("已核对连接版本、租户范围和关联配置").check();
    await click("确认发布");
    await click("去问数");
    await expect(root.locator(".ds-controls")).not.toContainText("单价");
    await label("数据集问题").fill("按门店统计金额");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("20.4");
    await click("数据集");
    await click("撤回");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "盘点计价" }),
    ).toContainText("已撤回");
    await click("数据连接");
    await click("盘点计价");
    await click("删除");
    await click("删除连接");
    await expect(root.getByRole("button", { name: "盘点计价" })).toHaveCount(0);
  });
}
