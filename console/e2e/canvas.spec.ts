import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("数据集看板 · 编辑、多级下钻、零值、版本与回到问数、多选比较、看板日期联动、看板换版、数据集历史恢复", async ({
    page,
  }) => {
    page.setDefaultTimeout(12500);
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const click = (name: string) =>
      root.getByRole("button", { name, exact: true }).click();
    await click("新建连接");
    await click("CSV 文件");
    await root.getByLabel("连接名称").fill("门店看板样例");
    await root.getByLabel("上传 CSV").setInputFiles({
      name: "stock.csv",
      mimeType: "text/csv",
      buffer: Buffer.from(
        "tenant,shop,qty,category,arrived\n0,甲,0,点心,2026-11-22\n0,甲,7.25,文具,2026-12-04\n0,乙,5,文具,2026-12-11\n",
      ),
    });
    await click("保存并建数据集");
    await expect(root.getByLabel("主表租户列")).toHaveValue("tenant");
    await click("配置字段");
    await root.getByLabel("主表shop角色").selectOption("text");
    await root.getByLabel("主表shop显示名").fill("门店");
    await root.getByLabel("主表qty角色").selectOption("number");
    await root.getByLabel("主表qty显示名").fill("库存量");
    await root.getByLabel("主表category角色").selectOption("text");
    await root.getByLabel("主表category显示名").fill("品类");
    await root.getByLabel("主表arrived角色").selectOption("day");
    await root.getByLabel("主表arrived显示名").fill("入库日");
    await click("预览并核对");
    await root.getByLabel("源端行数").fill("3");
    await root.getByLabel("源端库存量合计").fill("12.25");
    await click("确认发布");
    await click("去问数");
    await root.getByLabel("数据集问题").fill("按门店统计库存量");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("12.25");

    const label = (name: string) => root.getByLabel(name, { exact: true });
    await click("保存到看板");
    await label("看板名称").fill("盘点概况");
    await root.locator(".steps-list button").first().click();
    await label("展示类型2").selectOption("card");
    await label("组件宽度2").selectOption("4");
    await label("组件宽度1").selectOption("8");
    await label("下钻维度1").selectOption("品类");
    await label("添加下钻层级1").selectOption("入库日");
    await click("提前入库日");
    await expect(label("下钻维度1")).toHaveValue("入库日");
    await click("后移入库日");
    await expect(label("组件1第2级下钻")).toHaveValue("入库日");
    await click("删除层级入库日");
    await label("添加下钻层级1").selectOption("入库日");
    await click("预览看板");
    const values = root.locator(".board-widget .w-value b");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await label("分组排序1").selectOption("asc");
    await label("展示范围1").selectOption("first");
    await label("展示组数1").fill("");
    await expect(root.getByRole("button", { name: "预览看板" })).toBeDisabled();
    await label("展示组数1").fill("1");
    await label("组件标题2").fill("合计数量");
    await expect(values).toHaveCount(0);
    await click("预览看板");
    const amounts = root.locator(".w-row b");
    await expect(amounts).toHaveText(["5"]);
    await click("保存私有版");
    await expect(root.locator(".canvas h1")).toHaveText("盘点概况");
    const activeLevel = root.locator(".drill-trail [aria-current=step]");
    await expect(activeLevel).toHaveText("门店");
    await click("联动乙");
    await expect(activeLevel).toHaveText("品类");
    await click("联动文具");
    await expect(activeLevel).toHaveText("入库日");
    await expect(root.locator(".w-row button")).toContainText("2026-12-11");
    await click("返回到品类");
    await expect(activeLevel).toHaveText("品类");
    await expect(label("全局门店")).toHaveValue("乙");
    await expect(label("全局品类")).toHaveValue("");
    await click("返回到门店");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("区间入库日");
    const period = root.locator("dialog.board-period");
    const apply = period.getByRole("button", { name: "应用到看板" });
    await label("选择整月").fill("2024-02");
    await expect(label("结束日期")).toHaveValue("2024-02-29");
    await label("选择整月").fill("2026-12");
    await expect(label("开始日期")).toHaveValue("2026-12-01");
    await expect(label("结束日期")).toHaveValue("2026-12-31");
    await click("最近 7 天");
    await expect(label("选择整月")).toHaveValue("");
    await click("核对区间");
    await expect(period.locator(".row strong")).toHaveText(["5", "5"]);
    expect(
      await period
        .locator(".row strong")
        .first()
        .evaluate((e) => getComputedStyle(e).display),
    ).toBe("block");
    await label("结束日期").fill("2026-12-10");
    await expect(apply).toBeDisabled();
    await expect(period.locator(".row strong")).toHaveCount(0);
    await click("核对区间");
    await expect(period.getByRole("alert")).toContainText(
      "没有各组件共同可用的取值",
    );
    await page.keyboard.press("Escape");
    await expect(period).toHaveCount(0);
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("区间入库日");
    await click("最近 7 天");
    await click("核对区间");
    await apply.click();
    await expect(values).toHaveText(["5", "5"]);
    await expect(root.locator(".crumbs")).toContainText(
      "2026-12-05 至 2026-12-11",
    );
    await label("全局门店").selectOption("乙");
    await click("区间入库日");
    await expect(period).toContainText("应用后清除下级条件 · 门店");
    await click("最近 30 天");
    await click("核对区间");
    await apply.click();
    await expect(label("全局门店")).toHaveValue("");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("清空联动");
    await click("多选门店");
    const multi = root.locator("dialog.compare");
    await click("全选本页");
    await page.keyboard.press("Escape");
    await expect(multi).toHaveCount(0);
    await expect(label("全局门店")).toHaveValue("");
    await click("多选门店");
    await label("搜索可选门店").fill("乙");
    await click("勾选乙");
    await label("搜索可选门店").fill("甲");
    await click("勾选甲");
    await click("应用筛选");
    await expect(label("全局门店").locator("option:checked")).toHaveText(
      "已选 2 项",
    );
    await expect(values).toHaveText(["12.25", "12.25"]);
    await label("全局品类").selectOption("点心");
    await expect(values).toHaveText(["0", "0"]);
    await click("双向筛选");
    await expect(root.locator(".missing")).toContainText("乙 暂未匹配");
    await click("多选门店");
    await click("移除选项甲");
    await expect(
      multi.getByRole("button", { name: "应用筛选" }),
    ).toBeDisabled();
    await click("关闭多选");
    await click("移除品类联动");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("逐级联动");
    await click("清空联动");
    await expect(amounts).toHaveText(["5"]);
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("展开全部分组");
    await expect(amounts).toHaveText(["5", "7.25"]);
    await click("联动甲");
    await expect(values).toHaveText(["7.25", "7.25"]);
    await expect(amounts).toHaveText(["0"]);
    await click("联动点心");
    await expect(values).toHaveText(["0", "0"]);
    await expect(label("全局门店").locator("option")).toHaveCount(3);
    await click("双向筛选");
    await expect(label("全局门店").locator("option")).toHaveCount(2);
    await click("保存当前视图");
    await label("视图名称").fill("甲店点心");
    await label("默认打开此视图").check();
    await click("保存视图");
    await expect(root.locator(".views .active")).toHaveText("甲店点心");
    await click("恢复原始视图");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("应用视图");
    await expect(values).toHaveText(["0", "0"]);
    await expect(activeLevel).toHaveText("入库日");
    await click("我的视图");
    await click("筛选依据");
    await expect(root.locator(".reasons")).toContainText("随品类变化");
    await click("移除门店联动");
    await expect(label("全局门店")).toHaveValue("");
    await expect(values).toHaveText(["0", "0"]);
    await label("全局门店").selectOption("甲");
    await expect(values).toHaveText(["0", "0"]);
    await click("逐级联动");
    await expect(label("全局品类").locator("option")).toHaveCount(3);
    await click("返回一级");
    await expect(label("全局门店")).toHaveValue("");
    await click("清空联动");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("展开全部分组");
    await click("联动甲");
    await expect(values).toHaveText(["7.25", "7.25"]);
    await click("清空联动");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await label("全局门店").selectOption("乙");
    await expect(values).toHaveText(["5", "5"]);
    await expect(label("全局品类").locator("option")).toHaveCount(2);
    await click("编辑新版本");
    await click("上移组件2");
    await expect(label("展示组数2")).toHaveValue("1");
    await expect(label("组件2第2级下钻")).toHaveValue("入库日");
    await label("分组排序2").selectOption("desc");
    await label("看板名称").fill("盘点新版");
    await click("预览看板");
    await click("保存私有版");
    await expect(root.locator(".canvas h1")).toHaveText("盘点新版");
    await expect(amounts).toHaveText(["7.25"]);
    await expect(root.locator(".old-plans")).toHaveCount(0);
    await label("看板版本").selectOption({ index: 1 });
    await expect(root.locator(".canvas h1")).toHaveText("盘点概况");
    await expect(values).toHaveText(["0", "0"]);
    await expect(root.locator(".views .active")).toHaveText("甲店点心");
    await click("我的视图");
    await click("重命名");
    await label("视图名称").fill("点心库存");
    await click("确认名称");
    await expect(root.locator(".views .active")).toHaveText("点心库存");
    await click("取消默认");
    await expect(root.locator(".views .mark")).toHaveCount(0);
    await click("删除视图");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "删除视图", exact: true })
      .click();
    await expect(root.locator(".views article")).toHaveCount(0);
    await click("恢复原始视图");
    await expect(values).toHaveText(["12.25", "12.25"]);
    await click("联动乙");
    await expect(values).toHaveText(["5", "5"]);
    await root
      .getByRole("button", { name: "继续问数", exact: true })
      .first()
      .click();
    await expect(root.locator(".ds-total")).toHaveText("5");
    await click("数据集");
    const inventory = root
      .locator(".dataset-item")
      .filter({ hasText: "门店看板样例" });
    await inventory
      .getByRole("button", { name: "更新版本", exact: true })
      .click();
    await label("主表文件").setInputFiles({
      name: "second.csv",
      mimeType: "text/csv",
      buffer: Buffer.from(
        "tenant,shop,qty,category,arrived\n0,甲,0,点心,2026-11-22\n0,甲,8,文具,2026-12-04\n0,乙,5,文具,2026-12-11\n",
      ),
    });
    await click("配置字段");
    await label("主表shop显示名").fill("分店");
    await click("预览并核对");
    await label("源端行数").fill("3");
    await label("源端库存量合计").fill("13");
    await click("确认发布");
    await expect(inventory).toContainText("v2");
    await inventory
      .getByRole("button", { name: "去问数", exact: true })
      .click();
    await click("BI 看板");
    await root.locator(".board-item").filter({ hasText: "盘点新版" }).click();
    await click("核对新版");
    await label("新版字段 门店").selectOption("分店");
    await click("逐图对账");
    await expect(root.locator(".renewal .double .side strong")).toHaveText([
      "12.25",
      "13",
      "12.25",
      "13",
    ]);
    await label("已核对全部组件及筛选范围").check();
    await click("保存私有新版");
    await expect(values).toHaveText(["13", "13"]);
    await click("数据集");
    await inventory.getByRole("button", { name: "历史版本" }).click();
    await click("核对 v1");
    await expect(root.locator(".restore")).toContainText("12.25");
    await expect(root.locator(".restore")).toContainText("移除字段");
    await label("历史行数").fill("3");
    await label("历史库存量合计").fill("12.25");
    await label("恢复原因").fill("按结账单重建库存");
    await expect(
      root.getByRole("button", { name: "恢复为 v3" }),
    ).toBeDisabled();
    await label("确认整版恢复并重新授权").check();
    await click("恢复为 v3");
    await expect(inventory).toContainText("v3");
    await inventory.getByRole("button", { name: "历史版本" }).click();
    await expect(root.locator(".restore")).toContainText("按结账单重建库存");
    await click("返回数据集");
    await inventory.getByRole("button", { name: "撤回", exact: true }).click();
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "门店看板样例" }),
    ).toContainText("已撤回");
    await expect(root.getByRole("button", { name: "去问数" })).toHaveCount(0);
    await click("数据连接");
    await click("门店看板样例");
    await click("删除");
    await click("删除连接");
    await expect(
      root.getByRole("button", { name: "门店看板样例" }),
    ).toHaveCount(0);
  });
}
