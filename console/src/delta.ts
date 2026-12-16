export type Value = {
  before: string | null;
  after: string | null;
  difference: string | null;
  validBefore: number | null;
  validAfter: number | null;
};
export type Delta = {
  reason: string;
  inspect: boolean;
  axes: string[];
  totals: { name: string; value: Value }[];
  added: number;
  removed: number;
  changed: number;
  same: number;
};
export const labels = {
  changed: "变化",
  removed: "移除",
  added: "新增",
  same: "未变",
};
export type Status = keyof typeof labels;
export type Line = {
  label: string | null;
  status: Status;
  beforeRows: number | null;
  afterRows: number | null;
  value: Value;
};
export type Focus = { axis: string; measure: string; op: string };
export function display(v: string | null, rows: number | null) {
  return rows === null ? "—" : (v ?? "无值");
}
export function signed(n: string | null) {
  return n === null ? "—" : n === "0" || n.startsWith("-") ? n : "+" + n;
}
export function title(row: Line) {
  return row.status === "added"
    ? "新增分组（名称未发布）"
    : (row.label ?? "空值");
}
export function selection(rows: Line[], scope: string, query: string) {
  const key = query.trim().toLowerCase();
  return rows.filter(
    (r) =>
      (scope === "all" ||
        (scope === "diff" ? r.status !== "same" : r.status === scope)) &&
      (!key || title(r).toLowerCase().includes(key)),
  );
}
export function notice(d: Delta, wholeFile = true) {
  if (d.reason) return d.reason;
  if (!d.added && !d.removed && !d.changed)
    return "两版组合分组统计一致。相同统计下的明细替换无法识别。";
  return (
    (d.totals.length && d.totals.every((t) => t.value.before === t.value.after)
      ? "合计未变，分组发生变化。"
      : "") +
    (wholeFile && d.removed
      ? "请确认本次来源包含完整数据，避免只用新增记录覆盖上版。"
      : "")
  );
}
