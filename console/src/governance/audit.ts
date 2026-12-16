export type Row = {
  seq: string;
  actor: string;
  action: string;
  outcome: number;
  policy: string;
  happened: string;
};
export const outcomes = {
  all: "全部结果",
  success: "成功",
  denied: "拒绝访问",
  failed: "其他失败",
};
export type Category = keyof typeof outcomes;
export type Result = {
  items: Row[];
  ceiling: string;
  more: boolean;
  counts: Record<Category, number>;
  focus?: Pick<Row, "seq" | "actor" | "happened" | "policy">;
};
export const limit = 25;
export const maxExport = 5000;
export const quick = ["今天", "昨天", "近七天", "全部日期"] as const;
export function dates(period: (typeof quick)[number], now = Date.now()) {
  const day = (offset: number) =>
    new Date(now + 8 * 3600000 + offset * 86400000).toISOString().slice(0, 10);
  if (period === "全部日期") return { start: "", end: "" };
  return {
    start: day(period === "近七天" ? -6 : period === "昨天" ? -1 : 0),
    end: day(period === "昨天" ? -1 : 0),
  };
}
export function initial() {
  return {
    ...dates("近七天"),
    actor: "",
    action: "",
    q: "",
    outcome: "all" as Category,
  };
}
export type Filter = ReturnType<typeof initial>;
export function validate(f: Filter) {
  if (f.start && f.end && f.start > f.end) return "开始日期不能晚于结束日期";
  if (f.actor && !/^[0-9]{1,19}$/.test(f.actor))
    return "请输入完整的数字账号编号";
  return "";
}
export function stamp(time: string) {
  return new Date(Date.parse(time) + 8 * 3600000)
    .toISOString()
    .slice(0, 19)
    .replace("T", " ");
}
export function outcomeText(code: number) {
  if (code >= 200 && code < 300) return "成功";
  return (
    (
      {
        401: "身份未通过",
        403: "拒绝访问",
        404: "未找到",
        409: "状态冲突",
        422: "输入或条件无效",
        429: "请求过于频繁",
      } as Record<number, string>
    )[code] ?? (code >= 500 ? "服务异常" : "其他失败")
  );
}
export function fingerprint(s: string) {
  return /^[0-9a-f]{64}$/i.test(s);
}
export function route(
  f: Filter,
  ceiling = "",
  before = "",
  focus = "",
  download = false,
) {
  const p = new URLSearchParams({
    page: "true",
    summary: "true",
    limit: String(limit),
    ...(focus ? { focus, outcome: f.outcome } : f),
  });
  if (ceiling) p.set("ceiling", ceiling);
  if (download) p.set("export", "true");
  else if (before) p.set("before", before);
  return "audit?" + p;
}
