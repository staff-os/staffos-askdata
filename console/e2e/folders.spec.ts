import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("连接目录 · 跨页批量移动、重命名、冲突保护与清理", async ({
    page,
    baseURL,
  }) => {
    const call = async (path: string, data?: unknown) => {
      const result = await page.request.fetch("/api/askdata/" + path, {
        data,
        method: data ? "POST" : "GET",
        headers: { Origin: baseURL!, "X-Askdata": "1" },
      });
      expect(result.status()).toBe(200);
      return result.json();
    };
    const sources = [];
    for (let i = 1; i <= 11; i++)
      sources.push(
        await call("sources", {
          action: "save",
          name: "分仓测试" + i,
          ref: "csv",
          paused: false,
          intervalMinutes: 0,
        }),
      );
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const btn = (name: string) =>
      root.getByRole("button", { name, exact: true });
    const click = async (name: string) => btn(name).click();
    const field = (name: string) => root.getByLabel(name, { exact: true });
    await click("数据连接");
    await click("连接目录");
    await click("新建目录");
    await field("目录名称").fill("华东");
    await click("保存目录");
    await click("新建子目录");
    await field("目录名称").fill("门店");
    await click("保存目录");
    await click("选择目录 全部连接");
    await click("新建目录");
    await field("目录名称").fill("华东");
    await click("保存目录");
    await expect(root.getByRole("alert")).toContainText("同名");
    await click("取消");
    await click("查看连接");
    await field("搜索连接").fill("分仓测试");
    await field("选择本页连接").check();
    await click("下一页");
    await field("选择本页连接").check();
    await expect(root.locator(".chosen")).toContainText("已选 11 条");
    await click("移动到");
    await expect(btn("确认移动")).toBeDisabled();
    await field("搜索目录").fill("门店");
    await click("选择目录 华东 / 门店");
    await click("确认移动");
    await expect(btn("连接目录")).toContainText("华东 / 门店");
    await expect(root.locator(".dc-pagination")).toContainText("共 11 条");
    await click("刷新目录");
    await click("连接目录");
    await click("选择目录 华东");
    await expect(btn("删除目录")).toBeDisabled();
    await click("编辑目录");
    await field("目录名称").fill("东区");
    await click("保存目录");
    await click("选择目录 东区");
    await click("查看连接");
    await expect(root.locator(".folder-path").first()).toHaveText(
      "东区 / 门店",
    );
    await field("选择本页连接").check();
    await field("搜索连接").fill("分仓测试1");
    await expect(root.locator(".chosen")).toHaveCount(0);
    await click("连接目录");
    await click("编辑目录");
    const tree = (await call("sources")).folders;
    await call("sources?folders=true", {
      version: tree.version,
      action: "edit",
      id: tree.items.find((f: { name: string }) => f.name === "东区").id,
      name: "华东大区",
      parent: "",
    });
    await click("保存目录");
    await click("重新加载目录");
    await expect(btn("连接目录")).toContainText("华东大区");
    await page.setViewportSize({ width: 390, height: 940 });
    await click("连接目录");
    await expect(btn("选择目录 华东大区 / 门店")).toBeVisible();
    expect(
      await root
        .locator(".folder-panel")
        .evaluate((el) => el.scrollWidth <= el.clientWidth),
    ).toBe(true);
    await click("关闭目录");
    for (const s of sources) await call("sources", { ...s, action: "delete" });
    await click("刷新目录");
    await click("连接目录");
    for (const name of ["华东大区 / 门店", "华东大区"]) {
      await click("选择目录 " + name);
      await click("删除目录");
      await click("确认删除目录");
      await expect(btn("选择目录 " + name)).toHaveCount(0);
    }
    await click("查看连接");
  });
}
