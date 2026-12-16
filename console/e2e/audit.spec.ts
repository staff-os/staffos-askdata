import { test, expect } from "@playwright/test";
if (!process.env.ASK_E2E_PORTAL) {
  test("访问审计 · 精确筛选、同账号回看和工作簿导出", async ({ page }) => {
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const click = async (name: string) =>
      root.getByRole("button", { name, exact: true }).click();
    await click("审计记录");
    const field = (name: string) => root.getByLabel(name, { exact: true });
    const panel = root.locator(".gv-audit");
    await expect(panel.locator("tbody tr").first()).toBeVisible();
    await field("账号编号").fill("12-3");
    await click("查询审计");
    await expect(root.getByRole("alert")).toContainText("编号");
    await click("恢复已查条件");
    await field("访问接口").fill("/catalog");
    await expect(
      root.getByRole("button", { name: "导出 Excel" }),
    ).toBeDisabled();
    await click("查询审计");
    await expect(panel.locator(".changed")).toHaveCount(0);
    await expect(
      panel.locator("tbody tr").first().locator("td").nth(2),
    ).toHaveText("/catalog");
    await panel.locator(".categories button").nth(2).click();
    await expect(field("访问结果")).toHaveValue("denied");
    await panel.locator(".categories button").first().click();
    await expect(field("访问结果")).toHaveValue("all");
    await panel
      .getByRole("button", { name: "查看前后", exact: true })
      .first()
      .click();
    await expect(panel.locator(".focus-banner")).toContainText("前后各 5 分钟");
    await expect(panel.locator(".anchor")).toContainText("原事件");
    await click("返回检索结果");
    await expect(field("访问接口")).toHaveValue("/catalog");
    const file = page.waitForEvent("download", { timeout: 12000 });
    await click("导出 Excel");
    const dl = await file;
    expect(dl.suggestedFilename()).toMatch(/^访问审计-.+\.xlsx$/);
    expect(await dl.failure()).toBeNull();
    await click("重置");
    await expect(field("访问接口")).toHaveValue("");
  });
}
