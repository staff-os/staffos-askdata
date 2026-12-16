import { operations } from "./datasets";
import type { Impact, ImpactChange, ImpactValue, Answer } from "./vocabulary";

export const labels = { row: "行分组", column: "列分组", cell: "交叉项" };
export function position(c: ImpactChange) {
  const { kind, row, column } = c.axis;
  const label = (s: string | null) =>
    s == null ? "（空值）" : s === "" ? "（空文本）" : s;
  return kind === "row"
    ? label(row)
    : kind === "column"
      ? label(column)
      : label(row) + " × " + label(column);
}
export function delta(n: string | null) {
  if (n == null) return "—";
  return n === "0" || n.startsWith("-") ? n : "+" + n;
}
export function display(point: ImpactValue | null) {
  return point ? (point.value ?? "无有效数值") : "未命中";
}
export function caption(
  x: Pick<Answer, "measure" | "op" | "group">,
  column?: string | null,
) {
  const method =
    x.op === "metric" ? "指标" : x.op === "count" ? "计数" : operations[x.op];
  return [x.measure, method, [x.group, column].filter(Boolean).join(" × ")]
    .filter(Boolean)
    .join(" · ");
}
export function verdict(report: Impact, answer: Answer) {
  if (!report.before) return "生效版无法回答本题";
  if (!report.sameMeasure) return "度量或汇总方式已改变，不计算差额";
  if (!report.sameAxes) return "分组维度已改变，仅对比合计";
  const different = report.before.rows !== answer.rows;
  if (report.delta === "0" && report.changes.length)
    return "合计相同，分组有变化";
  if (report.delta === "0" && different) return "合计相同，命中行数有变化";
  if (report.delta == null) return "存在无有效数值的结果，差额留空";
  return report.delta === "0"
    ? "本题结果一致"
    : "合计变化 " + delta(report.delta);
}
export function filterChanges(
  items: ImpactChange[],
  kind: string,
  query: string,
) {
  const q = query.trim().toLocaleLowerCase();
  return items.filter(
    (c) =>
      (!kind || c.axis.kind === kind) &&
      position(c).toLocaleLowerCase().includes(q),
  );
}
