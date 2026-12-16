import { expect, test } from "@playwright/test";
import { mkdirSync } from "node:fs";

// 本地网关刻意不预登记任何数据库，验证自助入口和未配置时的安全失败。
if (!process.env.ASK_E2E_PORTAL) {
  test("无已有引用也能填写连接，端口校验、切换类型与窄屏、未保存确认", async ({
    page,
  }) => {
    await page.goto("/workspace/askdata");
    const root = page.frameLocator('iframe[src*="/apps/askdata"]').first();
    const button = (name: string) =>
      root.getByRole("button", { name, exact: true });
    const native: string[] = [];
    page.on("dialog", async (d) => {
      native.push(d.type());
      await d.dismiss();
    });
    await button("新建连接").click();
    await button("PostgreSQL").click();
    await button("返回连接列表").click();
    await button("新建连接").click();
    await button("PostgreSQL").click();
    await root.getByLabel("连接名称").fill("临时编辑");
    await root.getByLabel("连接名称").fill("");
    await button("返回连接列表").click();
    await button("新建连接").click();
    await button("PostgreSQL").click();
    await expect(button("直接配置")).toHaveAttribute("aria-pressed", "true");
    await expect(root.getByLabel("端口")).toHaveValue("5432");
    await expect(root.getByLabel("模式（Schema）")).toHaveValue("public");
    mkdirSync("test-results/proof", { recursive: true });
    await page.screenshot({ path: "test-results/proof/blank-direct.png" });
    await button("已有引用").click();
    await expect(root.getByText(/没有可用引用/)).toBeVisible();
    await button("直接配置").click();
    await root.getByLabel("连接名称").fill("门店流水");
    await root.getByLabel("服务器地址").fill("192.0.2.20");
    await root.getByLabel("数据库名称").fill("sales");
    await root.getByLabel("用户名").fill("report");
    await root.getByLabel("密码", { exact: true }).fill("temporary");
    const leave = root.getByRole("dialog", { name: "连接修改尚未保存" });
    await button("数据集").click();
    await expect(leave).toBeVisible();
    await expect(button("继续编辑")).toBeFocused();
    await expect(leave).not.toContainText("temporary");
    await page.keyboard.press("Escape");
    await expect(leave).toHaveCount(0);
    await expect(button("数据集")).toBeFocused();
    await button("返回连接列表").click();
    await button("继续编辑").click();
    await expect(root.getByLabel("密码", { exact: true })).toHaveValue(
      "temporary",
    );
    await button("数据集").click();
    await button("关闭并继续编辑").click();
    await expect(root.getByLabel("连接名称")).toHaveValue("门店流水");
    await root.getByLabel("端口").fill("65536");
    await expect(button("测试连接")).toBeDisabled();
    await root.getByLabel("端口").fill("5432");
    await button("测试连接").click();
    await expect(root.getByRole("alert")).toContainText("直连配置不可用");
    await expect(button("保存连接")).toBeDisabled();
    await button("更换类型").click();
    await button("MySQL").click();
    await button("放弃参数并更换").click();
    await expect(root.getByLabel("端口")).toHaveValue("3306");
    await expect(root.getByLabel("模式（Schema）")).toHaveCount(0);
    await expect(root.getByLabel("密码", { exact: true })).toHaveValue("");
    await page.setViewportSize({ width: 390, height: 844 });
    expect(
      await root
        .locator("body")
        .evaluate((b) => b.scrollWidth <= b.clientWidth),
    ).toBe(true);
    await page.setViewportSize({ width: 390, height: 1480 });
    await page.screenshot({ path: "test-results/proof/mobile-direct.png" });
    await button("返回连接列表").click();
    await expect(leave).toBeVisible();
    await expect(button("放弃修改并离开")).toBeInViewport();
    await button("放弃修改并离开").click();
    await expect(button("新建连接")).toBeVisible();
    expect(native).toEqual([]);
  });
}
