import { expect, test } from "@playwright/test";
import { mkdirSync } from "node:fs";

if (!process.env.ASK_E2E_PORTAL) {
  test("五千对象只渲染当前页，延迟的字段响应不覆盖新选择", async ({ page }) => {
    const objects = Array.from(
      { length: 5000 },
      (_, i) => "sales_" + String(i + 1).padStart(4, "0"),
    );
    const schema = "sales_reporting_archive_regional_performance_announcements";
    objects[4999] =
      "monthly_sales_archive_before_adjustments_and_state_checks_2026";
    let release!: () => void;
    const waiting = new Promise<void>((resolve) => (release = resolve));
    let calls = 0;
    await page.route("**/api/askdata/sources/test", (route) =>
      route.fulfill({ json: { status: "ok", objects } }),
    );
    await page.route("**/api/askdata/sources/metadata", async (route) => {
      const name = route.request().postDataJSON().object;
      if (name === objects[0]) await waiting;
      if (name === objects[1] && calls++ === 0)
        return route.fulfill({
          status: 422,
          json: { detail: "对象授权发生变化" },
        });
      return route.fulfill({
        json: [
          {
            name: "id_" + name,
            type: "bigint",
            description: "销售编号",
            primary: true,
          },
        ],
      });
    });
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const button = (name: string) =>
      root.getByRole("button", { name, exact: true });
    await button("新建连接").click();
    await button("PostgreSQL").click();
    for (const [label, text] of [
      ["连接名称", "销售归档"],
      ["服务器地址", "192.0.2.23"],
      ["模式（Schema）", schema],
      ["数据库名称", "sales"],
      ["用户名", "readonly"],
      ["密码", "test-only"],
    ])
      await root.getByLabel(label, { exact: true }).fill(text);
    await button("测试连接").click();
    await root.locator(".db-open").click();
    await expect(root.getByText("匹配 5000 / 5000 个对象")).toBeVisible();
    await expect(root.locator(".db-items button")).toHaveCount(8);
    await expect(button("保存连接")).toBeDisabled();
    const first = page.waitForResponse(
      (r) =>
        r.url().endsWith("/sources/metadata") &&
        r.request().postDataJSON().object === objects[0],
    );
    await button(objects[0]).click();
    await expect(button("使用此对象")).toBeDisabled();
    await button(objects[1]).click();
    await expect(root.getByRole("alert")).toContainText("对象授权发生变化");
    await button("重新读取").click();
    await expect(root.getByText("id_sales_0002")).toBeVisible();
    release();
    await first;
    await expect(root.getByText("id_sales_0002")).toBeVisible();
    await button("使用此对象").click();
    await expect(button("保存连接")).toBeEnabled();
    await root.locator(".db-open").click();
    await button("下一页对象").click();
    await expect(button("使用此对象")).toBeDisabled();
    await button("sales_0009").click();
    await expect(root.getByText("id_sales_0009")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(root.locator(".db-open")).toContainText("sales_0002");
    await page.setViewportSize({ width: 390, height: 844 });
    await root.locator(".db-open").click();
    await button("返回对象列表").click();
    await root.getByLabel("搜索表或视图").fill("UNKNOWN");
    await expect(root.getByText("没有匹配的对象")).toBeVisible();
    await button("清空搜索").click();
    await root
      .getByLabel("搜索表或视图")
      .fill(schema.toUpperCase() + ".MONTHLY");
    await button(objects[4999]).click();
    await expect(root.getByText("销售编号")).toBeVisible();
    await expect(root.getByRole("img", { name: "主键" })).toBeVisible();
    for (const selector of ["body", "dialog", ".db-detail", ".db-rows"])
      expect(
        await root
          .locator(selector)
          .first()
          .evaluate((e) => e.scrollWidth <= e.clientWidth + 1),
      ).toBe(true);
    mkdirSync("test-results/proof", { recursive: true });
    await root
      .getByRole("dialog")
      .screenshot({ path: "test-results/proof/long-mobile.png" });
    await button("使用此对象").click();
    await expect(root.locator(".db-open")).toContainText(objects[4999]);
    await root.getByLabel("用户名").fill("changed");
    await expect(root.locator(".db-open")).toHaveCount(0);
    await expect(button("保存连接")).toBeDisabled();
  });
}
