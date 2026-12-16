import { ref, watch } from "vue";
import { createChildBridge } from "./bridge";
const theme = (v: string) => {
  document.documentElement.dataset.theme = v;
};
export const bridge = createChildBridge({
  onInit: (v) => theme(v.theme),
  onThemeChange: theme,
});
// 业务组件只在目录已授权时挂载。收到拒绝后同步撤掉整个旧视图。
export const catalog = ref<Catalog>();
export const notice = ref(""),
  error = ref(""),
  busy = ref(false);
export async function api<T>(path: string, body?: unknown): Promise<T> {
  const r = await fetch("/api/askdata/" + path, {
    method: body === undefined ? "GET" : "POST",
    headers: { "X-Askdata": "1", "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  if (r.status === 401 || r.status === 403) {
    catalog.value = undefined;
    if (r.status === 401) bridge.notifySessionExpired();
  }
  const v = await r.json().catch(() => null);
  if (!r.ok || !v)
    throw Object.assign(
      Error(
        path === "catalog" && r.status >= 500
          ? "问数服务暂时无法加载数据目录，请重试。若仍失败，请联系管理员查看服务日志。"
          : v?.detail || v?.message || "无法完成操作，请检查授权和数据批次",
      ),
      { status: r.status },
    );
  return v;
}
export const opening = ref(false);

// 仅页面初次读取允许暂存导航。业务操作沿用原有互斥保护。
export function loadPage(fn: () => Promise<unknown>) {
  const start = () => execute(fn, "", true);
  if (busy.value) watch(busy, start, { once: true });
  else void start();
}
export function run(fn: () => Promise<unknown>, msg = "") {
  return execute(fn, msg, false);
}
async function execute(
  fn: () => Promise<unknown>,
  msg: string,
  initial: boolean,
) {
  if (busy.value) return;
  opening.value = initial;
  busy.value = true;
  notice.value = "";
  error.value = "";
  try {
    await fn();
    notice.value = msg;
  } catch (e) {
    error.value = e instanceof Error ? e.message : "服务不可用";
  } finally {
    opening.value = false;
    busy.value = false;
  }
}
export interface Catalog {
  datasets?: import("./datasets").Choice[];
  permissions: string[];
  active?: { batch: string };
  regions: string[];
  metrics: Record<string, string[]>;
  model: boolean;
  channel?: boolean;
  user: string;
}
export function allowed(c: Catalog, k: string) {
  return c.permissions.includes("askdata:" + k);
}
