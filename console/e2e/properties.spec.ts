import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("连接属性 · 保留配置版本、取消和冲突保护、筛选及暂停后交接", async ({
    page,
    baseURL,
  }) => {
    const api = async (path: string, data?: object) => {
      const r = await page.request.fetch("/api/askdata/" + path, {
        method: data ? "POST" : "GET",
        data,
        headers: { Origin: baseURL!, "X-Askdata": "1" },
      });
      expect(r.status()).toBe(200);
      return r.json();
    };
    const source = await api("sources", {
      action: "save",
      name: "独立属性验证",
      ref: "csv",
      paused: false,
      intervalMinutes: 0,
    });
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const button = (name: string) =>
      root.getByRole("button", { name, exact: true });
    const click = (name: string) => button(name).click();
    const field = (name: string) => root.getByLabel(name, { exact: true });
    const modal = root.getByRole("dialog", { name: "编辑连接属性" });
    const summary = root.getByRole("region", { name: "连接属性" });
    await click("数据连接");
    await field("搜索连接").fill(source.name);
    await click(source.name);
    await click("编辑属性");
    await field("业务说明").fill("暂不提交");
    await page.keyboard.press("Escape");
    await click("继续编辑");
    await expect(field("业务说明")).toHaveValue("暂不提交");
    await click("关闭属性");
    await click("放弃修改");
    await expect(summary).toContainText("暂无说明");
    await click("编辑属性");
    await field("连接名称").fill("新版名称");
    await api("sources?properties=save", {
      id: source.id,
      revision: 1,
      original: source.name,
      name: source.name,
      description: "另一位同事已更新",
      mode: "keep",
    });
    await click("保存属性");
    await expect(modal.getByRole("alert")).toContainText("已更新");
    await click("刷新属性");
    await click("放弃并刷新");
    await expect(summary).toContainText("另一位同事已更新");
    await click("编辑属性");
    await field("连接名称").fill("新版名称");
    await field("业务负责人").selectOption("self");
    await field("业务说明").fill("华东存货");
    await page.setViewportSize({ width: 390, height: 844 });
    expect(await modal.evaluate((e) => e.scrollWidth <= e.clientWidth)).toBe(
      true,
    );
    await click("保存属性");
    await expect(summary).toContainText("我负责");
    await expect(root.getByRole("heading", { name: "新版名称" })).toBeVisible();
    await page.setViewportSize({ width: 1460, height: 950 });
    await click("运行记录");
    await expect(
      root.getByText("更新连接名称、业务说明、负责人 · 配置仍为 v1"),
    ).toBeVisible();
    await click("返回连接列表");
    await field("搜索连接").fill("华东存货");
    await field("筛选负责人").selectOption("mine");
    await expect(button("新版名称")).toBeVisible();
    await field("筛选负责人").selectOption("vacant");
    await expect(button("新版名称")).toHaveCount(0);
    await field("筛选负责人").selectOption("mine");
    await click("新版名称");
    await click("暂停");
    await click("暂停连接");
    await click("新版名称");
    await click("编辑属性");
    await field("业务负责人").selectOption("clear");
    await click("保存属性");
    await expect(summary).toContainText("未分配");
    const directory = await api("sources");
    const entry = directory.sources.find(
      (v: { id: string }) => v.id === source.id,
    );
    expect(entry.revision).toBe(2);
    expect(entry.paused).toBe(true);
    await api("sources", {
      ...entry,
      action: "delete",
      propertyToken: directory.properties[source.id].token,
    });
    expect((await api("sources")).properties[source.id]).toBeUndefined();
  });
}
