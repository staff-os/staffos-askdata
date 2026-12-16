import { test, expect, type Page } from "@playwright/test";

async function prepare(page: Page) {
  await page.goto("/workspace/askdata");
  const ui = page.frameLocator('iframe[src*="/apps/askdata"]').first();
  const button = (name: string) =>
    ui.getByRole("button", { name, exact: true });
  await button("数据连接").click();
  await expect(button("新建连接")).toBeVisible();
  return { ui, button, current: ui.locator('nav [aria-current="page"]') };
}

// 真实按下和松开之间挂载目标组件，不能靠随机等待碰运气。
async function hold(page: Page, url: string, status = 200) {
  let release!: () => void;
  const waiting = new Promise<void>((resolve) => (release = resolve));
  await page.route(
    url,
    async (route) => {
      await waiting;
      if (status === 200) await route.continue();
      else await route.fulfill({ status, json: { detail: "测试拒绝" } });
    },
    { times: 1 },
  );
  return release;
}
if (!process.env.ASK_E2E_PORTAL) {
  test("菜单切换 · 按下后加载，松开仍转到数据连接", async ({ page }) => {
    const { button, current, ui } = await prepare(page);
    const file = "**/assets/DatasetCenter-*.js";
    const release = await hold(page, file);
    const finish = await hold(page, "**/api/askdata/sources");
    try {
      const loading = page.waitForRequest(file);
      await button("数据集").click();
      await loading;
      await button("数据连接").hover();
      await page.mouse.down();
      release();
      await expect(ui.getByRole("status")).toContainText("正在加载数据集");
      await page.mouse.up();
      await expect(ui.getByRole("status")).toContainText(
        "加载后切换到数据连接",
      );
      await expect(current).toHaveText("数据集");
    } finally {
      release();
      finish();
    }
    await expect(current).toHaveText("数据连接");
    await expect(button("新建连接")).toBeVisible();
  });
  test("菜单切换 · 用户主动刷新期间仍锁定导航", async ({ page }) => {
    const { button, current, ui } = await prepare(page);
    const finish = await hold(page, "**/api/askdata/sources");
    try {
      await button("刷新目录").click();
      await expect(ui.getByRole("status")).toContainText("正在处理…");
      await expect(button("数据集")).toBeDisabled();
      await expect(button("取消切换")).toHaveCount(0);
    } finally {
      finish();
    }
    await expect(button("数据集")).toBeEnabled();
    await expect(current).toHaveText("数据连接");
  });
  for (const status of [200, 503, 403]) {
    test("菜单切换 · 取消、改选和身份失效 " + status, async ({ page }) => {
      const { button, ui, current } = await prepare(page);
      const finish = await hold(page, "**/api/askdata/sources", status);
      const targets: string[] = [];
      page.on("request", (r) => {
        if (r.url().includes("/api/askdata/boards")) targets.push("boards");
      });
      try {
        await button("数据集").click();
        await expect(ui.getByRole("status")).toContainText("正在加载数据集");
        await button("数据连接").click();
        await button("取消切换").click();
        await expect(button("取消切换")).toHaveCount(0);
        await button("BI 看板").click();
        await button("数据集").click();
        await expect(button("取消切换")).toHaveCount(0);
        await button("BI 看板").click();
        await button("数据连接").focus();
        await page.keyboard.press("Enter");
        await expect(ui.getByRole("status")).toContainText(
          "加载后切换到数据连接",
        );
      } finally {
        finish();
      }
      if (status === 403) {
        await expect(ui.getByRole("alert")).toHaveText("测试拒绝");
        await expect(current).toHaveCount(0);
        await button("重试").click();
        await expect(current).toBeVisible();
      } else {
        await expect(current).toHaveText("数据连接");
        await expect(button("新建连接")).toBeVisible();
        await expect(ui.getByRole("alert")).toHaveCount(0);
      }
      expect(targets).toEqual([]);
      await expect(button("取消切换")).toHaveCount(0);
    });
  }
}
