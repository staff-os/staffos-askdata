import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("数据集行列权限 · 双人对照、选值、脱敏、预览失效与变更记录、授权到期管理", async ({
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
    await root.getByLabel("连接名称").fill("授权样例");
    await field("上传 CSV").setInputFiles({
      name: "stock.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,shop,qty\n0,甲,3\n0,乙,5\n"),
    });
    await click("保存并建数据集");
    await click("配置字段");
    for (const [col, role, label] of [
      ["shop", "text", "门店"],
      ["qty", "number", "件数"],
    ]) {
      await field("主表" + col + "角色").selectOption(role);
      await field("主表" + col + "显示名").fill(label);
    }
    await click("预览并核对");
    await field("源端行数").fill("2");
    await field("源端件数合计").fill("8");
    await click("确认发布");
    await click("行列权限");
    await click("新增授权");
    await field("对象类型").selectOption("org");
    await click("选择主组织");
    await field("搜索授权候选").fill("门店");
    await click("查找候选");
    await root
      .locator(".subject-results button")
      .filter({ hasText: "门店运营部" })
      .click();
    await expect(root.locator(".subject-identity")).toContainText(
      "912345678901234567",
    );
    await field("对象类型").selectOption("user");
    await expect(root.locator(".subject-identity")).not.toContainText(
      "912345678901234567",
    );
    await expect(
      root.getByRole("button", { name: "预览生效范围" }),
    ).toBeDisabled();
    await field("对象类型").selectOption("org");
    await click("选择主组织");
    await field("搜索授权候选").fill("SHOP");
    await click("查找候选");
    await root
      .locator(".subject-results button")
      .filter({ hasText: "门店运营部" })
      .click();
    await click("添加条件");
    await expect(
      root.getByRole("button", { name: "预览生效范围" }),
    ).toBeDisabled();
    await field("甲").check();
    await field("门店权限").selectOption("脱敏");
    await click("预览生效范围");
    await expect(root.locator(".decision")).toContainText("1 / 2 行");
    await expect(root.locator(".decision tbody")).toContainText("******");
    await click("添加核对成员");
    await field("搜索核对成员").fill("817233");
    await click("查找成员");
    await expect(
      root
        .locator(".sample-members .subject-results button")
        .filter({ hasText: "顾晓" }),
    ).toBeDisabled();
    await field("搜索核对成员").fill("817234");
    await click("查找成员");
    await root
      .locator(".sample-members .subject-results button")
      .filter({ hasText: "许晴" })
      .click();
    await expect(root.locator(".decision")).toHaveCount(0);
    await click("预览生效范围");
    await expect(root.locator(".comparison article")).toContainText("许晴");
    await expect(root.locator(".comparison article")).toContainText("拒绝访问");
    await click("移除核对成员 817234");
    await expect(root.getByRole("button", { name: "确认应用" })).toBeDisabled();
    await click("预览生效范围");
    await click("添加条件组（或）");
    const second = root.getByRole("group", { name: "条件组 2", exact: true });
    await expect(root.locator(".decision")).toHaveCount(0);
    await expect(
      root.getByRole("button", { name: "预览生效范围" }),
    ).toBeDisabled();
    await second.getByLabel("甲", { exact: true }).check();
    await click("预览生效范围");
    await expect(root.getByRole("alert")).toContainText("重复");
    await second.getByLabel("乙", { exact: true }).check();
    await click("预览生效范围");
    await expect(root.locator(".decision")).toContainText("2 / 2 行");
    await expect(root.locator(".row-counts > div").last()).toContainText(
      "命中 2 行新增 1 行",
    );
    await click("移除第 1 组");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "移除条件组", exact: true })
      .click();
    await expect(root.locator(".decision")).toHaveCount(0);
    await click("移除条件 1");
    await expect(
      root.getByRole("dialog", { name: "移除最后一条行条件" }),
    ).toContainText("开放全部行");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "取消", exact: true })
      .click();
    await expect(field("乙")).toBeChecked();
    await field("乙").uncheck();
    await click("仅选中指标");
    await expect(root.locator(".indicator-grant")).toContainText(
      "禁用全部指标",
    );
    await expect(root.getByRole("button", { name: "确认应用" })).toBeDisabled();
    await field("件数权限").selectOption("隐藏");
    await expect(root.getByRole("button", { name: "确认应用" })).toBeDisabled();
    await click("预览生效范围");
    await click("确认应用");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "应用授权", exact: true })
      .click();
    await expect(root.locator(".directory")).toContainText(
      "912345678901234567",
    );
    await expect(root.locator(".grant .band").last()).toContainText(
      "禁用全部指标",
    );
    await click("按人排查");
    await click("双人对照");
    const sides = root.locator(".pair-side");
    const choose = async (i: number, id: string) => {
      await sides.nth(i).getByRole("button", { name: "选择人员" }).click();
      const dialog = root.getByRole("dialog");
      const search = async (key: string) => {
        await dialog.getByLabel("搜索授权候选").fill(key);
        await dialog.getByRole("button", { name: "查找候选" }).click();
      };
      if (i === 1) {
        await search("817234");
        await expect(
          dialog.locator(".subject-results button").filter({ hasText: "许晴" }),
        ).toBeDisabled();
      }
      await search(id);
      await dialog
        .locator(".subject-results button")
        .filter({ hasText: id })
        .click();
    };
    await choose(0, "817234");
    await choose(1, "817233");
    await expect(root.locator(".scope-comparison .coverage")).toBeVisible();
    const width = await root
      .locator(".scope-comparison")
      .evaluate((e) => e.clientWidth);
    expect(
      await root
        .locator(".scope-comparison .ledger")
        .evaluate((e) => e.clientWidth),
    ).toBeGreaterThan(width * 0.95);
    expect(
      await sides
        .first()
        .locator(".subject-identity > div")
        .evaluate((e) => e.clientWidth),
    ).toBeGreaterThan(140);
    await field("只看差异").uncheck();
    await field("检索对照项目").fill("件数");
    await expect(root.locator(".scope-comparison tbody tr")).toHaveCount(1);
    await page.route(
      "**/api/askdata/policies?*action=comparePeople",
      (route) =>
        route.fulfill({
          status: 409,
          contentType: "application/json",
          body: "{}",
        }),
      { times: 1 },
    );
    await click("重新对照");
    await expect(root.locator(".scope-comparison .waiting")).toContainText(
      "未取得对照结果",
    );
    await expect(root.locator(".scope-comparison .coverage")).toHaveCount(0);
    await click("重新对照");
    await sides.first().getByRole("button", { name: "单独排查" }).click();
    await expect(root.locator(".audit-scope .summary")).toContainText("许晴");
    await click("返回授权列表");
    await click("变更记录");
    await expect(root.locator(".grant article")).toContainText("禁用全部指标");
    await expect(root.locator(".grant article")).toContainText("隐藏 件数");
    await click("到期管理");
    await field("全选筛选结果").check();
    await field("新截止时间").fill("2099-12-22T23:00");
    await field("变更原因").fill("盘点延长");
    await click("预览批量变更");
    await expect(root.locator(".expiry-review")).toContainText("设置期限");
    await field("变更原因").fill("项目调整");
    await expect(root.locator(".expiry-review")).toHaveCount(0);
    await click("预览批量变更");
    await click("确认改期 1 条");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "修改期限", exact: true })
      .click();
    await expect(root.locator(".grant article")).toContainText("项目调整");
    await click("到期管理");
    await field("全选筛选结果").check();
    await click("批量停用");
    await field("变更原因").fill("项目结束");
    await click("预览批量变更");
    await click("确认停用 1 条");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "停用授权", exact: true })
      .click();
    await expect(root.locator(".grant article")).toContainText("项目结束");
    await click("到期管理");
    await expect(field("全选筛选结果")).toBeDisabled();
    await click("返回授权列表");
    await click("数据集");
    await click("撤回");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "授权样例" }),
    ).toContainText("已撤回");
    await click("数据连接");
    await click("授权样例");
    await click("删除");
    await click("删除连接");
    await expect(root.getByRole("button", { name: "授权样例" })).toHaveCount(0);
  });
}
