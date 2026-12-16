import { conditions, type Answer } from "./vocabulary";
import { operations } from "./datasets";
export type QueryShape = Pick<Answer, "measure" | "op" | "group" | "cross"> & {
  column?: string;
};
function column(q: QueryShape) {
  return q.cross?.field || q.column || "";
}
export function axesLabel(row: string, col?: string) {
  return col ? row + " × " + col : row;
}
export function shapeLabel(q: QueryShape) {
  const op =
    q.op === "metric"
      ? "已发布指标"
      : q.op === "count"
        ? "计数"
        : operations[q.op];
  return [
    q.measure,
    op,
    q.group ? "按" + axesLabel(q.group, column(q)) + "分组" : "不分组",
  ].join(" · ");
}
export function shapeChanges(before: QueryShape, after: QueryShape) {
  return (["measure", "op", "group"] as const)
    .filter((k) => before[k] !== after[k])
    .map((k) => ({ measure: "度量", op: "汇总", group: "分组" })[k])
    .concat(column(before) !== column(after) ? ["列维度"] : []);
}
export function unsupportedFilters(filters: Filter[], axes?: string[]) {
  return filters
    .filter((f) => axes && !axes.includes(f.field))
    .map((f) => f.field);
}
export type Group = Answer["groups"][number];
export type View = "bar" | "line" | "table";
export type Condition = import("./vocabulary").Fixed;
export type Filter = Condition & {
  exclude?: boolean;
  through?: string;
};
export function valuesOf(f?: Filter) {
  return f ? [f.value, ...(f.also || [])] : [];
}
export function setValues(
  filters: Filter[],
  field: string,
  values: string[],
  exclude: boolean,
) {
  if (!values.length) return filters.filter((f) => f.field !== field);
  const [value, ...also] = values;
  const next: Filter = { field, value };
  if (also.length) next.also = also;
  if (exclude) next.exclude = true;
  return filters.some((f) => f.field === field)
    ? filters.map((f) => (f.field === field ? next : f))
    : [...filters, next];
}
export function valueText(f: Filter) {
  if (f.through) return f.value + " 至 " + f.through;
  if (!f.exclude && !f.also?.length) return f.value;
  return (
    (f.exclude ? "排除" : "包含") +
    valuesOf(f)
      .map((v) => "「" + v + "」")
      .join("、")
  );
}
export function filterText(f: Filter, gap = " ") {
  return (
    f.field +
    (f.through || f.exclude || f.also?.length ? gap : gap + "=" + gap) +
    valueText(f)
  );
}
export type Rank = { order: "asc" | "desc"; limit?: number | null };
export function rankLabel(rank: Rank) {
  if (!rank.limit) return rank.order === "asc" ? "数值升序" : "数值降序";
  return (rank.order === "asc" ? "最低 " : "最高 ") + rank.limit + " 组";
}
export type Turn = {
  id: string;
  parent: string | null;
  time: string;
  intent: {
    rank?: Rank;
    query: {
      measure: string;
      group: string;
      column?: string;
      op: string;
      condition: Condition | null;
      hits?: Answer["hits"];
      indicatorAlias?: string;
    };
    filters: Filter[];
  };
};
export type Calendar = {
  role: "day" | "month";
  earliest: string | null;
  latest: string | null;
};
export function recentPeriod(latest: string, length: number) {
  const month = latest.length === 7;
  const date = new Date((month ? latest + "-01" : latest) + "T00:00:00Z");
  if (month) date.setUTCMonth(date.getUTCMonth() - length + 1);
  else date.setUTCDate(date.getUTCDate() - length + 1);
  return date.toISOString().slice(0, latest.length);
}
export type Choices = {
  calendar?: Calendar | null;
  intent: Turn["intent"];
  fixed: Condition[];
  fields: string[];
  field: string;
  matched: number;
  items: { value: string; rows: number }[];
  total: number;
  page: number;
  more: boolean;
};
export function changeFilter(filters: Filter[], field: string, value?: string) {
  const previous = filters.find((c) => c.field === field);
  if (
    (previous && !previous.through && previous.value === value) ||
    value === undefined
  )
    return filters.filter((c) => c.field !== field);
  return previous
    ? filters.map((c) => (c.field === field ? { field, value } : c))
    : [...filters, { field, value }];
}
export type Response = { turn: Turn; answer: Answer };
export function fixedConditions(q: Turn["intent"]["query"]) {
  const term = q.hits?.find((h) => h.term.field === q.measure)?.term;
  return term ? conditions(term) : q.condition ? [q.condition] : [];
}
export function heading(q: Turn["intent"]["query"]) {
  const label = operations[q.op as keyof typeof operations] || "";
  return (
    (q.group ? "按" + axesLabel(q.group, q.column) + " · " : "") +
    label +
    q.measure
  );
}
export function summary(t: Pick<Turn, "intent">) {
  const q = t.intent.query;
  const fixed = fixedConditions(q);
  return [
    heading(q),
    ...(t.intent.rank ? [rankLabel(t.intent.rank)] : []),
    ...[...fixed, ...t.intent.filters].map((f) => filterText(f, "")),
  ].join(" · ");
}
export function initialView(answer: Answer): View {
  if (answer.cross) return "table";
  if (
    answer.groups.length < 2 ||
    !answer.group ||
    answer.groups.every((g) => g.value === null)
  )
    return "table";
  return /日期|月份|季度|年月|时间|年份/.test(answer.group) ? "line" : "bar";
}
// 服务端保留十进制原值。排序不经 JS 浮点数，避免把长金额误判成并列。
function decimal(a: string, b: string) {
  const [aa, af = ""] = a.replace(/^-/, "").split(".");
  const [bb, bf = ""] = b.replace(/^-/, "").split(".");
  const sign = (v: string) => (v.startsWith("-") && /[1-9]/.test(v) ? -1 : 1);
  const width = Math.max(af.length, bf.length);
  return (
    sign(a) - sign(b) ||
    sign(a) *
      (aa.length - bb.length ||
        aa.localeCompare(bb) ||
        af.padEnd(width, "0").localeCompare(bf.padEnd(width, "0")))
  );
}
export function ordered(groups: Group[], by: string) {
  if (by === "original") return groups;
  return [...groups].sort((a, b) => {
    if (a.value === null || b.value === null)
      return Number(a.value === null) - Number(b.value === null);
    return (by === "asc" ? 1 : -1) * decimal(a.value, b.value);
  });
}
export function insight(groups: Group[], unit: string) {
  const values = ordered(
    groups.filter((g) => g.value !== null),
    "desc",
  );
  if (!values.length) return "没有有效数值，空值未按零计算。";
  if (values.length === 1) return "当前只有一个有效分组，无法比较高低。";
  const top = values[0].value!,
    bottom = values.at(-1)!.value!;
  if (decimal(top, bottom) === 0)
    return (
      "全部 " + values.length + " 个有效分组相同，均为 " + top + unit + "。"
    );
  function extreme(value: string) {
    const matches = values.filter((g) => decimal(g.value!, value) === 0);
    return (
      (matches[0].label ?? "空值") +
      (matches.length > 1 ? "等 " + matches.length + " 组并列" : "") +
      "（" +
      value +
      unit +
      "）"
    );
  }
  return "最高为" + extreme(top) + "，最低为" + extreme(bottom) + "。";
}
