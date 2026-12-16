import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("业务词典 · 数据集入口、私人草稿、冲突校验、术语示例、术语多值条件、逐条试问与送审", async ({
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
    await root.getByLabel("连接名称").fill("词典样例");
    await field("上传 CSV").setInputFiles({
      name: "stock.csv",
      mimeType: "text/csv",
      buffer: Buffer.from("tenant,shop,qty,grade\n0,甲,3,普通\n0,乙,5,重点\n"),
    });
    await click("保存并建数据集");
    await click("配置字段");
    for (const [col, role, label] of [
      ["shop", "text", "门店"],
      ["grade", "text", "档位"],
      ["qty", "number", "件数"],
    ]) {
      await field("主表" + col + "角色").selectOption(role);
      await field("主表" + col + "显示名").fill(label);
    }
    await click("预览并核对");
    await field("源端行数").fill("2");
    await field("源端件数合计").fill("8");
    await click("确认发布");
    await click("业务词典");
    await click("创建词典");
    await click("批量导入");
    const upload = field("选择词典文件");
    const header = "术语,业务域,业务对象,绑定字段,业务释义,同义词";
    const row = "库存量,供应链,存货,件数,门店当前可用的件数,库存";
    const send = async (value: string) =>
      upload.setInputFiles({
        name: "dictionary.csv",
        mimeType: "text/csv",
        buffer: Buffer.from(value),
      });
    await send(header + "\n" + row + "\n库房,供应链,门店,隐藏列,门店位置,");
    await expect(root.locator(".term-import .invalid")).toContainText("公开");
    await click("需修正 1");
    await expect(root.locator(".records article")).toHaveCount(1);
    await click("全部 2");
    await click("应用到编辑区");
    await expect(field("术语名称")).toHaveValue("库存量");
    await expect(field("术语同义词")).toHaveValue("库存");
    await click("批量导入");
    await send(header + "\n" + row.replace("当前", "上期"));
    await expect(field("导入第 2 条")).not.toBeChecked();
    await expect(root.locator(".previous")).toContainText("当前");
    await field("导入第 2 条").check();
    await expect(
      root.getByRole("button", { name: "应用到编辑区", exact: true }),
    ).toBeDisabled();
    await click("重新核对");
    await expect(
      root.getByRole("button", { name: "应用到编辑区", exact: true }),
    ).toBeEnabled();
    await click("返回编辑");
    await expect(field("业务释义")).toHaveValue("门店当前可用的件数");
    await field("术语名称").fill("库存量");
    await root.getByLabel("绑定字段").selectOption("件数");
    await field("业务域").fill("供应链");
    await field("业务对象").fill("存货");
    await field("术语同义词").fill("门店");
    await field("业务释义").fill("门店当前可用的件数");
    await field("词典试问").fill("按门店统计库存量");
    await click("试问");
    await expect(root.getByRole("alert")).toContainText("重名");
    await field("术语同义词").fill("库存");
    await click("添加使用说明");
    await field("负责人").fill("仓储组");
    await field("示例问法").fill("按门店统计记录数");
    await field("反例").fill("销售量请另查");
    await click("试问");
    await expect(root.getByRole("alert")).toContainText("未命中本条");
    await field("示例问法").fill("按门店统计库存");
    await click("保存草稿");
    await click("继续草稿");
    await expect(field("术语同义词")).toHaveValue("库存");
    await click("试问");
    await expect(root.locator(".voc .out b")).toHaveText("8");
    await expect(root.locator(".term-trials article")).toContainText(
      "命中「库存」",
    );
    const impact = root.getByRole("region", { name: "同题对比" });
    await expect(impact).toContainText("生效版无法回答本题");
    await expect(impact).toContainText("未配置词典");
    await field("负责人").fill("仓储部");
    await expect(impact).toHaveCount(0);
    await expect(root.locator(".term-trials")).toHaveCount(0);
    await expect(root.getByRole("button", { name: "提交复核" })).toBeDisabled();
    await field("固定条件").selectOption("门店");
    await field("固定条件值").fill("甲");
    await click("门店 选择 乙");
    await expect(field("门店 可选值 2")).toHaveValue("乙");
    await click("试问");
    await expect(root.locator(".voc .out b")).toHaveText("8");
    await expect(root.locator(".voc .hits")).toContainText("「甲」或「乙」");
    await click("门店 添加同组值");
    await field("门店 可选值 3").fill("乙");
    await expect(root.locator(".criteria .warning")).toContainText("重复值");
    await click("移除门店值 3");
    await click("移除门店值 2");
    await expect(root.locator(".voc .out")).toHaveCount(0);
    await click("添加条件");
    await expect(field("固定条件 2")).toHaveValue("档位");
    await field("固定条件值 2").fill("重点");
    await click("试问");
    await expect(root.getByRole("alert")).toContainText("没有同时命中");
    await field("固定条件值 2").fill("普通");
    await click("试问");
    await expect(root.locator(".voc .out b")).toHaveText("3");
    await expect(root.locator(".voc .hits")).toContainText(
      "门店 = 甲 且 档位 = 普通",
    );
    const trace = root.locator(".voc .trace");
    await trace.locator("summary").click();
    await expect(trace.locator(".column")).toContainText("qty");
    await click("条件 2 · 档位 = 普通");
    await expect(trace.locator(".column")).toContainText("grade");
    await expect(trace.locator(".origin")).toContainText("发布留档");
    await expect(trace.locator(".impact")).toContainText("条件 2 · 档位");
    await click("移除条件 1");
    await expect(trace.locator(".column")).toContainText("qty");
    await expect(field("固定条件")).toHaveValue("档位");
    await click("移除条件 1");
    await expect(field("固定条件")).toHaveValue("");
    await field("业务释义").fill("全部门店的在库件数");
    await expect(root.locator(".voc .out")).toHaveCount(0);
    await expect(root.getByRole("button", { name: "提交复核" })).toBeDisabled();
    await click("试问");
    await click("查看业务域 供应链");
    await click("添加术语");
    await expect(field("业务域")).toHaveValue("供应链");
    await field("术语名称").fill("分店");
    await field("业务域").fill("供应链/网点");
    await field("绑定字段").selectOption("门店");
    await field("业务释义").fill("库存所在门店");
    await click("试问");
    await expect(root.locator(".voc .out")).toBeVisible();
    await click("查看业务域 供应链");
    await field("搜索业务词典").fill("分店");
    await expect(root.locator(".terms-list button")).toHaveCount(1);
    await click("调整业务域");
    await field("目标业务域").fill("运营/华东/仓储");
    await expect(root.locator(".directory .issue")).toContainText("三级");
    await field("目标业务域").fill("运营/库存");
    await expect(root.locator(".directory li")).toHaveCount(2);
    await click("应用调整");
    await expect(root.locator(".voc .out")).toHaveCount(0);
    await click("查看业务域 运营/库存/网点");
    await expect(field("术语名称")).toHaveValue("分店");
    await expect(field("业务域")).toHaveValue("运营/库存/网点");
    await field("搜索业务词典").fill("不存在");
    await expect(root.getByRole("button", { name: "移除术语" })).toHaveCount(0);
    await click("查看业务域 运营");
    await expect(root.locator(".terms-list button")).toHaveCount(2);
    await click("试问");
    await click("提交复核");
    await expect(root.locator(".term-trials article")).toHaveCount(2);
    await expect(root.locator(".voc")).toContainText("仓储部");
    await expect(root.locator(".decision")).toContainText("等待其他人复核");
    await click("数据集");
    await click("撤回");
    await root
      .getByRole("dialog")
      .getByRole("button", { name: "撤回数据集", exact: true })
      .click();
    await expect(
      root.locator(".dataset-item").filter({ hasText: "词典样例" }),
    ).toContainText("已撤回");
    await click("数据连接");
    await click("词典样例");
    await click("删除");
    await click("删除连接");
    await expect(root.getByRole("button", { name: "词典样例" })).toHaveCount(0);
  });
}
