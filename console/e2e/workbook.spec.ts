import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("工作簿接入 · 标题、合计排除、工作表切换、重传和分组对账", async ({
    page,
  }) => {
    const uploads: string[] = [];
    page.on("request", (req) => {
      if (req.url().includes("/api/askdata/") && req.method() === "POST")
        uploads.push(req.postData() || "");
    });
    page.setDefaultTimeout(15000);
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const button = (name: string) =>
      root.getByRole("button", { name, exact: true });
    const click = (name: string) => button(name).click();
    const field = (name: string) => root.getByLabel(name, { exact: true });
    const file = "../docs/source-example/inventory.xlsx";
    await click("数据连接");
    await click("新建连接");
    await click("Excel 工作簿");
    await field("上传 Excel").setInputFiles({
      name: "broken.xlsx",
      mimeType: "application/octet-stream",
      buffer: Buffer.from("not a workbook"),
    });
    await expect(root.getByRole("alert")).toContainText("无法打开工作簿");
    await expect(button("测试连接")).toBeDisabled();
    await field("连接名称").fill("工作簿门店库存");
    await field("上传 Excel").setInputFiles(file);
    const select = field("工作表");
    await expect(select.locator("option")).toHaveText(["填表说明", "门店盘点"]);
    await select.selectOption({ label: "门店盘点" });
    await expect(root.locator(".book .issue")).toContainText("合并单元格");
    await field("标题行").fill("2");
    await expect(root.locator(".book .issue")).toContainText("C6");
    await field("结束行").fill("5");
    await expect(root.locator(".book .summary")).toContainText(
      "3 条数据 · 6 列 · 4 个空值",
    );
    expect(uploads.join("")).not.toContain("0012,12,2026");
    await click("使用此工作表");
    await click("测试连接");
    await expect(root.locator(".dc-test .dc-ok")).toContainText(
      "4 个空值 · 1 列全空",
    );
    const probe = uploads.map((x) => x && JSON.parse(x)).find((x) => x?.file);
    expect(probe.file).toContain('0,0012,12,2026-12-01,"仓库,东",');
    expect(probe.file).toContain('0,0012,8,2026-12-01,"临时""复核""",');
    await field("结束行").fill("4");
    await expect(button("保存并建数据集")).toBeDisabled();
    await expect(root.locator(".dc-test .dc-ok")).toHaveCount(0);
    await click("使用此工作表");
    await select.selectOption({ label: "填表说明" });
    await expect(button("测试连接")).toBeDisabled();
    const use = async () => {
      await select.selectOption({ label: "门店盘点" });
      await field("标题行").fill("2");
      await field("结束行").fill("5");
      await click("使用此工作表");
    };
    await use();
    await click("保存并建数据集");
    await expect(field("主表租户列")).toHaveValue("tenant");
    await field("主表文件").setInputFiles(file);
    await expect(button("配置字段")).toBeDisabled();
    await use();
    await expect(field("主表租户列")).toHaveValue("tenant");
    await click("配置字段");
    await field("主表shop角色").selectOption("text");
    await field("主表shop显示名").fill("门店编号");
    await field("主表qty角色").selectOption("number");
    await field("主表qty显示名").fill("库存量");
    await field("主表day角色").selectOption("day");
    await field("主表day显示名").fill("日期");
    await click("预览并核对");
    await field("源端行数").fill("3");
    await field("源端库存量合计").fill("25");
    await click("确认发布");
    await click("去问数");
    await field("数据集问题").fill("按门店编号统计库存量");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("25");
    await expect(root.getByText("0012", { exact: true }).first()).toBeVisible();
    await click("数据连接");
    await click("工作簿门店库存");
    await click("字段质量");
    const profileFile = field("选择质量检查 CSV 或 Excel");
    await expect(profileFile).toBeEnabled();
    await profileFile.setInputFiles(file);
    await use();
    await click("开始检查");
    await expect(field("字段质量统计")).toContainText("spare");
    await click("数据集");
    const item = root
      .locator(".dataset-item")
      .filter({ hasText: "工作簿门店库存" });
    await item.getByRole("button", { name: "更新版本", exact: true }).click();
    await expect(field("主表文件")).toBeEnabled();
    await field("主表文件").setInputFiles(
      "../docs/source-example/inventory-next.xlsx",
    );
    await use();
    await click("配置字段");
    await click("预览并核对");
    const delta = root.locator(".dataset-delta");
    await expect(delta).toContainText("合计未变，分组发生变化");
    await expect(field("源端行数")).toHaveValue("");
    await click("核对分组");
    await expect(delta.locator(".group-row")).toHaveCount(2);
    await expect(
      delta.locator(".group-row").filter({ hasText: "0012" }),
    ).toContainText("-3");
    await field("搜索上版分组").fill("0015");
    await expect(delta.locator(".group-row")).toHaveCount(1);
    await expect(delta.locator(".group-row")).toContainText("+3");
    await field("核对汇总方式").selectOption("avg");
    await expect(delta.locator(".group-row")).toHaveCount(0);
    await click("核对分组");
    await expect(
      delta.locator(".group-row").filter({ hasText: "0012" }),
    ).toContainText("-1.5");
    await field("源端行数").fill("3");
    await field("源端库存量合计").fill("25");
    await click("确认发布");
    await expect(
      root.locator(".dataset-item").filter({ hasText: "工作簿门店库存" }),
    ).toContainText("v2");
    const update = () =>
      item.getByRole("button", { name: "更新版本", exact: true }).click();
    await update();
    const append = root.getByRole("button", { name: /^追加文件/ });
    await append.click();
    const batch = field("追加主表文件");
    await expect(batch).toHaveCSS("opacity", "0");
    await expect(batch).toHaveCSS("position", "absolute");
    await batch.setInputFiles({
      name: "bad.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,qty\n0,6"),
    });
    await expect(root.getByRole("alert")).toContainText("缺少原列");
    await expect(button("设置防重规则")).toBeDisabled();
    const next = async () => {
      await batch.setInputFiles("../docs/source-example/dispatch-add.xlsx");
      await click("使用此工作表");
      await click("设置防重规则");
      await expect(button("预览并核对")).toBeDisabled();
      await field("日期").check();
      await click("预览并核对");
    };
    await next();
    await expect(root.locator(".append-proof")).toContainText("发布 6 行");
    await expect(field("本批行数")).toHaveValue("");
    await field("本批行数").fill("3");
    await field("本批库存量合计").fill("13");
    await click("确认追加");
    await expect(item).toContainText("v3");
    await update();
    await click("更新记录");
    await expect(root.locator(".imports")).toContainText("追加 3 行");
    await append.click();
    await next();
    await expect(root.getByRole("alert")).toContainText("与上版重叠");
    await click("返回数据集");
    await click("放弃修改并离开");
    await update();
    await click("更新记录");
    await click("更正本批");
    const replacement = field("更正主表文件");
    await replacement.setInputFiles("../docs/source-example/dispatch-day3.csv");
    await click("核对原批范围");
    await click("预览并核对");
    await expect(root.getByRole("alert")).toContainText("防重范围不一致");
    await click("上一步");
    await replacement.setInputFiles(
      "../docs/source-example/dispatch-correct.xlsx",
    );
    await click("使用此工作表");
    await click("核对原批范围");
    await click("预览并核对");
    const result = root.locator(".correction-proof");
    await expect(result).toContainText("更正 v3");
    await expect(result).toContainText("合计 13 → 16");
    await field("本批行数").fill("2");
    await field("本批库存量合计").fill("16");
    await expect(button("确认更正")).toBeDisabled();
    await field("确认更正范围").check();
    await click("确认更正");
    await expect(item).toContainText("v4");
    await update();
    await click("更新记录");
    await expect(root.locator(".imports")).toContainText("已由 v4 更正");
    await expect(button("更正本批")).toHaveCount(1);
    await click("预览移除");
    await expect(root.locator(".batch-proof")).toContainText("移除 v4");
    await click("取消预览");
    await click("更新记录");
    for (const [verb, rows, sum, version] of [
      ["移除", "3", "25", "v5"],
      ["恢复", "5", "41", "v6"],
    ]) {
      await click("预览" + verb);
      await expect(root.locator(".dataset-delta")).toContainText(
        "将使用已发布快照",
      );
      await expect(root.locator(".dataset-delta")).not.toContainText(
        "覆盖上版",
      );
      await expect(field("发布后行数")).toHaveValue("");
      await field("发布后行数").fill(rows);
      await field("发布后库存量合计").fill(sum);
      await expect(button("确认" + verb)).toBeDisabled();
      await field("确认" + verb + "范围").check();
      await click("确认" + verb);
      await expect(item).toContainText(version);
      await update();
      await click("更新记录");
      await expect(root.locator(".imports")).toContainText(
        "已由 " + version + " " + verb,
      );
    }
    await expect(button("预览恢复")).toHaveCount(0);
    await click("返回数据集");
    await click("放弃修改并离开");
    await item.getByRole("button", { name: "撤回", exact: true }).click();
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "工作簿门店库存" }),
    ).toContainText("已撤回");
    await click("数据连接");
    await click("工作簿门店库存");
    await click("删除");
    await click("删除连接");
    await expect(button("工作簿门店库存")).toHaveCount(0);
    expect(uploads.join("")).not.toMatch(/EXCLUDED-|\.xlsx|填表说明|SUM\(C3/);
  });
}
