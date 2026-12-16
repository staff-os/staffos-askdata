import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("通用数据集 · 从 CSV 到发布、问数、条件变更和撤回", async ({ page }) => {
    page.setDefaultTimeout(12500);
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const click = (name: string) =>
      root.getByRole("button", { name, exact: true }).click();
    await click("新建连接");
    await click("CSV 文件");
    await root.getByLabel("连接名称").fill("门店库存");
    const file = {
      name: "stock.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,shop,qty\n0,甲,0\n0,甲,7.25\n0,乙,5\n"),
    };
    await root.getByLabel("上传 CSV").setInputFiles({
      name: "stock.tsv",
      mimeType: "text/tab-separated-values",
      buffer: Buffer.from(
        "本月\ntenant\tshop\tqty\n0\t甲\t0\n0\t甲\t7.25\n0\t乙\t5\n合计",
      ),
    });
    await expect(root.getByLabel("列分隔符")).toHaveValue("\t");
    await expect(root.getByLabel("标题行", { exact: true })).toHaveValue("2");
    await expect(root.getByRole("alert")).toContainText("第 6 条记录");
    await root.getByLabel("结束行", { exact: true }).fill("5");
    await click("应用读取设置");
    await expect(
      root.getByRole("button", { name: "保存并建数据集", exact: true }),
    ).toBeEnabled();
    await root.getByLabel("结束行", { exact: true }).fill("4");
    await expect(
      root.getByRole("button", { name: "保存并建数据集", exact: true }),
    ).toBeDisabled();
    await root.getByLabel("结束行", { exact: true }).fill("5");
    await click("应用读取设置");
    await click("保存并建数据集");
    await expect(root.getByLabel("主表租户列")).toHaveValue("tenant");
    await click("配置字段");
    await root.getByLabel("主表shop角色").selectOption("text");
    await root.getByLabel("主表shop显示名").fill("门店");
    await root.getByLabel("主表qty角色").selectOption("number");
    await root.getByLabel("主表qty显示名").fill("库存量");
    await click("预览并核对");
    await root.getByLabel("源端行数").fill("3");
    await root.getByLabel("源端库存量合计").fill("12.25");
    await click("确认发布");
    await click("去问数");
    await root.getByLabel("数据集问题").fill("按门店统计库存量");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("12.25");
    await root.getByLabel("筛选维度").selectOption("门店");
    await expect(root.locator(".ds-total")).toHaveCount(0);
    await root.getByLabel("等于").fill("甲");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("7.25");
    await click("调整筛选");
    const dialog = root.getByRole("dialog", { name: "调整筛选" });
    await expect(dialog).toContainText("匹配 2 行");
    await dialog.getByLabel("搜索筛选值").fill("乙");
    await click("选值乙");
    await expect(dialog).toContainText("匹配 1 行");
    await click("取消");
    await expect(root.locator(".ds-total")).toHaveText("7.25");
    await click("调整筛选");
    await click("选值乙");
    await click("应用并查询");
    await expect(root.locator(".ds-total")).toHaveText("5");
    await click("返回上一步");
    await expect(root.locator(".ds-total")).toHaveText("7.25");
    await click("数据连接");
    await click("门店库存");
    await expect(
      root.getByRole("button", { name: "删除", exact: true }),
    ).toHaveCount(0);
    await click("字段质量");
    await expect(root.getByRole("button", { name: "开始检查" })).toBeDisabled();
    const profileFile = root.getByLabel("选择质量检查 CSV 或 Excel");
    await expect(profileFile).toBeEnabled();
    await profileFile.setInputFiles(file);
    await click("开始检查");
    await root.getByLabel("按字段质量筛选").selectOption("重复");
    await expect(root.getByLabel("选为键列 qty")).toHaveCount(0);
    await root.getByLabel("选为键列 shop").check();
    await click("核验选中列");
    await expect(root.locator(".verdict")).toContainText("额外重复 1 行");
    await root.getByLabel("按字段质量筛选").selectOption("");
    await root.getByLabel("选为键列 qty").check();
    await expect(root.locator(".verdict")).toHaveCount(0);
    await click("核验选中列");
    await expect(root.locator(".verdict")).toContainText(
      "本次数据可唯一标识每一行",
    );
    await click("下游影响");
    await expect(root.locator(".impact table")).toContainText("库存量");
    const search = root.getByLabel("搜索下游数据集或字段");
    expect(
      await search.evaluate((input) => {
        const icon = input
          .parentElement!.querySelector("svg")!
          .getBoundingClientRect();
        return (
          input.getBoundingClientRect().left +
          parseFloat(getComputedStyle(input).paddingLeft) -
          icon.right
        );
      }),
    ).toBeGreaterThan(2);
    await page.setViewportSize({ width: 390, height: 980 });
    expect(
      await root
        .locator(".impact")
        .evaluate((el) => el.scrollWidth <= el.clientWidth),
    ).toBe(true);
    await page.setViewportSize({ width: 1536, height: 1000 });
    await expect(root.locator(".impact table")).toContainText("租户列");
    await root.getByLabel("搜索下游数据集或字段").fill("不存在的列");
    await expect(root.locator(".impact .dc-empty")).toBeVisible();
    await click("清空筛选");
    await expect(root.locator(".impact .mapping")).toContainText(
      "重新上传 CSV",
    );
    await click("数据集");
    const inventory = root
      .locator(".dataset-item")
      .filter({ hasText: "门店库存" });
    await inventory
      .getByRole("button", { name: "更新版本", exact: true })
      .click();
    await root.getByLabel("主表文件").setInputFiles({
      name: "changed.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,location,units\n0,甲,0\n0,甲,7.25\n0,乙,5\n"),
    });
    await click("配置字段");
    const qty = root.getByLabel("匹配新列库存量");
    const shop = root.getByLabel("匹配新列门店");
    await expect(qty.locator("option")).toHaveCount(4);
    await expect(
      root.getByRole("button", { name: "预览并核对" }),
    ).toBeDisabled();
    await qty.selectOption("col:units");
    await expect(shop.locator("option")).toHaveCount(3);
    await expect(root.getByLabel("units汇总", { exact: true })).toHaveValue(
      "sum",
    );
    await shop.selectOption("col:location");
    await expect(root.getByLabel("主表location显示名")).toHaveValue("门店");
    await click("撤销处理门店");
    await expect(root.getByLabel("主表location角色")).toHaveValue("");
    await shop.selectOption("remove");
    await click("预览并核对");
    await expect(root.locator(".mapping-review")).toContainText(
      "原业务名已移除",
    );
    await root.getByLabel("源端行数").fill("3");
    await root.getByLabel("源端库存量合计").fill("12.25");
    await expect(root.getByRole("button", { name: "确认发布" })).toBeDisabled();
    await root.getByLabel("已核对缺失字段的匹配与移除").check();
    await click("确认发布");
    await expect(inventory).toContainText("v2");
    await click("去问数");
    await root.getByLabel("数据集问题").fill("库存量合计");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("12.25");
    await click("数据连接");
    await click("新建连接");
    await click("CSV 文件");
    await root.getByLabel("连接名称").fill("迁移库存");
    const targetFile = {
      name: "new.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,units\n0,1\n0,7.25\n0,5\n"),
    };
    await root.getByLabel("上传 CSV").setInputFiles(targetFile);
    await click("保存连接");
    await click("数据集");
    await inventory
      .getByRole("button", { name: "更新版本", exact: true })
      .click();
    const grant = await page.request.post("/api/askdata/policies", {
      headers: { "X-Askdata": "1", Origin: new URL(page.url()).origin },
      data: {
        subject: "user-234",
        enabled: true,
        regions: ["华东", "华北", "华南", "华中", "西北", "西南", "东北"],
        metrics: ["net", "paid", "refund"],
        channel: true,
        minGroup: 0,
      },
    });
    expect(grant.ok()).toBeTruthy();
    await click("选择读者");
    await root.getByLabel("搜索读者").fill("林君");
    await click("查找读者");
    await expect(root.locator(".candidate")).toContainText("仓储部");
    await click("选择用户 234");
    await page.setViewportSize({ width: 390, height: 900 });
    const actions = root.locator(".reader-box footer button");
    await expect(actions).toHaveCount(2);
    expect(
      await actions.evaluateAll((buttons) =>
        buttons.every(
          (b) => b.offsetHeight < 50 && b.scrollWidth <= b.clientWidth,
        ),
      ),
    ).toBe(true);
    await page.setViewportSize({ width: 1536, height: 1000 });
    await click("确定选择");
    await expect(root.locator(".reader-names")).toContainText("林君");
    const main = root.getByLabel("主表连接", { exact: true });
    const option = main.locator("option").filter({ hasText: "迁移库存" });
    await main.selectOption((await option.getAttribute("value"))!);
    await expect(root.locator(".reader-line")).toContainText("仅自己");
    await root.getByLabel("主表文件").setInputFiles(targetFile);
    await click("带入匹配配置");
    await click("配置字段");
    await expect(root.getByLabel("主表units显示名")).toHaveValue("库存量");
    await click("预览并核对");
    await expect(root.locator(".transfer")).toContainText("仅自己可见");
    await root.getByLabel("源端行数").fill("3");
    await root.getByLabel("源端库存量合计").fill("13.25");
    await expect(root.getByRole("button", { name: "确认发布" })).toBeDisabled();
    await root.getByLabel("已核对新旧连接与字段映射").check();
    await click("确认发布");
    await expect(inventory).toContainText("v3");
    await click("去问数");
    await root.getByLabel("数据集问题").fill("库存量合计");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("13.25");
    await click("数据集");
    await click("撤回");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "门店库存" }),
    ).toContainText("已撤回");
    await expect(root.getByRole("button", { name: "去问数" })).toHaveCount(0);
    await click("数据连接");
    await click("门店库存");
    await click("删除");
    await click("删除连接");
    await expect(root.getByRole("button", { name: "门店库存" })).toHaveCount(0);
    await click("迁移库存");
    await click("删除");
    await click("删除连接");
    await expect(root.getByRole("button", { name: "迁移库存" })).toHaveCount(0);
  });
}
