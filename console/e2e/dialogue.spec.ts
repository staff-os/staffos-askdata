import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("数据集对话 · 切图、只看分组、连续追问、返回与清空、多选与排除、日期区间、发布质量规则、问数收藏、双维交叉问数", async ({
    page,
  }) => {
    page.setDefaultTimeout(12500);
    await page.route(
      "**/api/askdata/catalog",
      (route) => route.fulfill({ status: 500, json: { message: "内部错误" } }),
      { times: 1 },
    );
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const click = (name: string) =>
      root.getByRole("button", { name, exact: true }).click();
    await expect(root.getByRole("alert")).toContainText(
      "问数服务暂时无法加载数据目录",
    );
    await click("重试");
    await click("新建连接");
    await click("CSV 文件");
    await root.getByLabel("连接名称").fill("分店余量");
    await root.getByLabel("上传 CSV").setInputFiles({
      name: "stock.csv",
      mimeType: "text/csv",
      buffer: Buffer.from(
        "tenant,shop,qty,arrived\n0,甲,0,2026-11-22\n0,甲,7.25,2026-12-04\n0,乙,5,2026-12-11\n",
      ),
    });
    await click("保存并建数据集");
    await expect(root.getByLabel("主表租户列")).toHaveValue("tenant");
    await click("配置字段");
    await root.getByLabel("主表shop角色").selectOption("text");
    await root.getByLabel("主表shop显示名").fill("门店");
    await root.getByLabel("主表qty角色").selectOption("number");
    await root.getByLabel("主表qty显示名").fill("库存量");
    await root.getByLabel("主表arrived角色").selectOption("day");
    await root.getByLabel("主表arrived显示名").fill("入库日");
    await click("发布质量规则");
    await root.getByLabel("业务唯一键门店").check();
    await root.getByLabel("必填字段库存量").check();
    await root.getByLabel("质量日期字段").selectOption("入库日");
    await root.getByLabel("质量开始时间").fill("2026-12-01");
    await root.getByLabel("质量结束时间").fill("2026-12-31");
    await click("预览并核对");
    const report = root.locator(".quality-result");
    await expect(report).toContainText("重复 1 行");
    await expect(report).toContainText("越界 1 行");
    await root.getByLabel("源端行数").fill("3");
    await root.getByLabel("源端库存量合计").fill("12.25");
    await expect(root.getByRole("button", { name: "确认发布" })).toBeDisabled();
    await click("上一步");
    await root.getByLabel("业务唯一键入库日").check();
    await root.getByLabel("质量开始时间").fill("2026-11-01");
    await click("预览并核对");
    await expect(report).toContainText("全部通过");
    await root.getByLabel("源端行数").fill("3");
    await root.getByLabel("源端库存量合计").fill("12.25");
    await click("确认发布");
    await click("去问数");
    await root.getByLabel("数据集问题").fill("按门店和入库日统计库存量");
    await click("查询数据集");
    const matrix = root.locator(".matrix");
    await expect(matrix.locator("tbody tr")).toHaveCount(2);
    await expect(matrix.locator("tfoot td")).toHaveText([
      "0",
      "7.25",
      "5",
      "12.25",
    ]);
    const shop = matrix.locator("tbody tr").filter({ hasText: "甲" });
    await expect(shop.locator("td")).toHaveText([
      "0",
      "7.25",
      "无记录",
      "7.25",
    ]);
    await shop.locator(".cell").first().click();
    await expect(matrix.locator(".cell-detail")).toContainText(
      "甲 / 2026-11-22 / 0 · 1 行",
    );
    await click("柱形图");
    await expect(matrix.locator(".dialogue-chart svg")).toBeVisible();
    await expect(matrix.locator(".matrix-legend span")).toHaveCount(3);
    await click("交换行列");
    await expect(matrix.locator("tbody tr")).toHaveCount(3);
    await expect(root.getByLabel("列维度", { exact: true })).toHaveValue(
      "门店",
    );
    await click("取消列分组");
    await expect(matrix).toHaveCount(0);
    await root.getByLabel("数据集问题").fill("按门店统计库存量");
    await click("查询数据集");
    await expect(root.locator(".ds-total")).toHaveText("12.25");

    const total = root.locator(".ds-total");
    await expect(root.locator(".dialogue-chart svg")).toBeVisible();
    await click("折线图");
    await expect(
      root.getByRole("button", { name: "折线图", exact: true }),
    ).toHaveAttribute("aria-pressed", "true");
    const follow = async (text: string) => {
      await root.getByLabel("追问内容", { exact: true }).fill(text);
      await click("继续追问");
    };
    await follow("前1名");
    const groups = root.locator(".ds-plot:not(.heading)");
    await expect(total).toHaveText("12.25");
    await expect(groups).toHaveCount(1);
    await expect(groups).toContainText("甲");
    await click("展开全部分组");
    await expect(groups).toHaveCount(2);
    await click("恢复榜单");
    await click("后1名");
    await expect(groups).toContainText("乙");
    await click("返回上一步");
    await expect(groups).toContainText("甲");
    await click("取消排名");
    await expect(groups).toHaveCount(2);
    await click("只看乙");
    await expect(total).toHaveText("5");
    await click("返回上一步");
    await expect(total).toHaveText("12.25");
    await follow("只看甲");
    await expect(total).toHaveText("7.25");
    await click("调整口径");
    const modal = root.locator("dialog.reframe");
    await expect(modal).toContainText("门店 = 甲");
    await expect(
      modal.getByRole("button", { name: "试算对比" }),
    ).toBeDisabled();
    await modal.getByLabel("调整汇总").selectOption("avg");
    await click("试算对比");
    await expect(modal.locator(".candidate b")).toHaveText("3.625");
    await modal.getByLabel("调整分组").selectOption("");
    await expect(
      modal.getByRole("button", { name: "应用为新步骤" }),
    ).toHaveCount(0);
    await page.keyboard.press("Escape");
    await expect(modal).toHaveCount(0);
    await expect(total).toHaveText("7.25");
    await click("调整口径");
    await modal.getByLabel("调整度量").selectOption("记录数");
    await expect(modal.getByLabel("调整汇总")).toBeDisabled();
    await click("试算对比");
    await expect(modal.locator(".candidate b")).toHaveText("2");
    await click("应用为新步骤");
    await expect(total).toHaveText("2");
    await click("返回上一步");
    await expect(total).toHaveText("7.25");
    await follow("改为平均");
    await expect(total).toHaveText("3.625");
    const basis = root.locator("dialog.dataset-basis");
    await click("查询依据与反馈");
    await expect(basis).toContainText("7.25 ÷ 2 → 3.625");
    await expect(basis.locator(".trace")).toContainText("沿用");
    await expect(
      basis.getByRole("button", { name: "提交反馈" }),
    ).toBeDisabled();
    await basis.getByLabel("结果反馈").selectOption("筛选有误");
    await page.keyboard.press("Escape");
    await expect(basis).toBeHidden();
    await click("查询依据与反馈");
    await expect(basis.getByLabel("结果反馈")).toHaveValue("");
    await basis.getByLabel("结果反馈").selectOption("符合预期");
    await click("提交反馈");
    await expect(basis.locator(".receipt")).toContainText("反馈已记录");
    await click("关闭查询依据");
    await click("查询依据与反馈");
    await expect(basis.locator(".receipt")).toContainText("符合预期");
    await click("关闭查询依据");
    await click("返回上一步");
    await expect(total).toHaveText("7.25");
    await click("查询依据与反馈");
    await expect(basis.getByLabel("结果反馈")).toHaveValue("");
    await click("关闭查询依据");
    await click("取消分组");
    await expect(root.locator(".ds-plot")).toHaveCount(0);
    await expect(total).toHaveText("7.25");
    await click("新问题");
    await expect(total).toHaveCount(0);
    await click("问数历史");
    const items = root.locator(".recent>button");
    await expect(items).toHaveCount(12);
    await items.filter({ hasText: "门店 × 入库日" }).last().click();
    await expect(matrix.locator("tbody tr")).toHaveCount(2);
    await click("问数历史");
    await items.filter({ hasText: "按门店 · " }).last().click();
    await expect(total).toHaveText("12.25");
    await click("调整筛选");
    const choices = root.locator("dialog.choices");
    await click("多选");
    await click("全选本页");
    await expect(
      choices.getByRole("button", { name: "单选", exact: true }),
    ).toBeDisabled();
    await expect(choices).toContainText("匹配 3 行");
    await click("排除");
    await expect(choices).toContainText("匹配 0 行");
    await click("移除选值甲");
    await expect(choices).toContainText("匹配 2 行");
    await click("应用并查询");
    await expect(total).toHaveText("7.25");
    await expect(root.locator(".filter-tags")).toContainText("门店 排除「乙」");
    await follow("只看甲、乙");
    await expect(total).toHaveText("12.25");
    await click("查询依据与反馈");
    await expect(basis.locator(".trace")).toContainText(
      "排除「乙」 → 包含「甲」、「乙」",
    );
    await click("关闭查询依据");
    await click("调整筛选");
    await click("筛选字段入库日");
    await click("区间");
    await click("最近 7 天");
    await expect(choices.getByLabel("开始日期")).toHaveValue("2026-12-05");
    await choices.getByLabel("结束日期").fill("2026-12-04");
    await expect(choices).toContainText("开始时间不能晚于结束时间");
    await expect(
      choices.getByRole("button", { name: "应用并查询" }),
    ).toBeDisabled();
    await expect(
      choices.getByRole("button", { name: "核对区间" }),
    ).toBeDisabled();
    await click("放弃修改");
    await click("最近 7 天");
    await click("核对区间");
    await expect(choices).toContainText("匹配 1 行");
    await click("应用并查询");
    await expect(total).toHaveText("5");
    await expect(root.locator(".filter-tags")).toContainText(
      "2026-12-05 至 2026-12-11",
    );
    await follow("只看2026年12月");
    await expect(total).toHaveText("12.25");
    await click("收藏问题");
    await expect(
      root.getByRole("button", { name: "已收藏", exact: true }),
    ).toBeVisible();
    await click("问数历史");
    await click("清空历史");
    const clearHistory = root.getByRole("dialog", { name: "清空问数历史" });
    await expect(clearHistory).toContainText("个人收藏会保留");
    await expect(
      clearHistory.getByRole("button", { name: "取消", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("Enter");
    await expect(clearHistory).toHaveCount(0);
    await expect(
      root.getByRole("button", { name: "清空历史", exact: true }),
    ).toBeFocused();
    await expect(total).toHaveText("12.25");
    await click("清空历史");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "清空历史", exact: true })
      .click();
    await expect(total).toHaveCount(0);
    await click("问数历史");
    await expect(root.locator(".recent")).toContainText("没有可以恢复的记录");
    await click("我的收藏");
    const shelf = root.getByLabel("个人收藏", { exact: true });
    await expect(shelf).toContainText("2026-12-01 至 2026-12-31");
    await root.getByLabel("搜索收藏").fill("不存在");
    await click("清除搜索");
    await click("重新提问");
    await expect(total).toHaveText("12.25");
    await click("我的收藏");
    await shelf.getByRole("button", { name: "移除", exact: true }).click();
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "移除收藏", exact: true })
      .click();
    await expect(shelf).toContainText("清空历史后仍可使用收藏");
    await click("数据集");
    await click("撤回");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "分店余量" }),
    ).toContainText("已撤回");
    await expect(root.getByRole("button", { name: "去问数" })).toHaveCount(0);
    await click("数据连接");
    await click("分店余量");
    await click("删除");
    await click("删除连接");
    await expect(root.getByRole("button", { name: "分店余量" })).toHaveCount(0);
  });
}
