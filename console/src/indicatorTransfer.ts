import {
  type Plan,
  type Workspace,
  type Rule,
  type Previous,
  axes,
  kind,
} from "./indicators";
import { rangeOf, type FilterGroup } from "./metricFilter";
import type { ModelField } from "./datasets";

export function upstream(p: Plan) {
  return [p.left, p.right].filter((v): v is Plan => !!v);
}
function depth(p: Plan): number {
  return 1 + Math.max(0, ...upstream(p).map(depth));
}
export function ordering(items: Plan[]) {
  return [...items].sort(
    (a, b) => depth(a) - depth(b) || a.rule.code.localeCompare(b.rule.code),
  );
}
export function target(p: Plan | undefined | null, s: Workspace) {
  return p
    ? s.registered?.items.find((n) => n.rule.code === p.rule.code)
    : undefined;
}
export function progress(p: Plan, s: Workspace) {
  const registered = target(p, s);
  const draft = s.drafts?.find((t) => t.form.rule.code === p.rule.code);
  const pending = s.pending?.find((t) => t.form.rule.code === p.rule.code);
  if (registered) return { name: "已发布", tab: 0, id: registered.id };
  if (pending) return { name: "待复核", tab: 2, id: pending.id };
  if (draft) return { name: "私人草稿", tab: 1, id: draft.id };
  return {
    name: upstream(p).some((n) => !target(n, s)) ? "待发布上游" : "可核对",
    tab: -1,
    id: "",
  };
}
function criteria(group?: FilterGroup): { field: string; value: string }[] {
  return group ? [...group.values, ...group.groups.flatMap(criteria)] : [];
}
export function pairs(
  p: Plan,
  s: Workspace,
  source: Previous,
  fields: ModelField[],
) {
  const r = p.rule;
  const base = kind(r.op) === "基础" && r.op !== "count" ? r.left : "";
  const filters = criteria(rangeOf(r)).map((item) => item.field);
  const left = target(p.left, s);
  const right = target(p.right, s);
  const common = axes(fields, left, right);
  return source.fields
    .filter(
      (f) =>
        r.axes.includes(f.label) ||
        base === f.label ||
        r.timeField === f.label ||
        filters.includes(f.label),
    )
    .map((f) => {
      const label = f.label;
      const axis = r.axes.includes(label);
      const condition = filters.includes(label);
      const choices = fields.filter(
        (n) =>
          n.role === f.role &&
          (!axis || common.includes(n.label)) &&
          (!condition || left?.rule.axes.includes(n.label)),
      );
      const roles = [
        base === label ? "计算来源" : "",
        r.timeField === label ? "取数时间" : "",
        axis ? "适用维度" : "",
        condition ? "固定条件" : "",
      ]
        .filter(Boolean)
        .join(" / ");
      return {
        label,
        roles,
        choices,
        optional: r.timeField !== label && base !== label && !condition,
        to: choices.find((c) => c.label === label)?.label ?? "",
      };
    });
}
export type Match = ReturnType<typeof pairs>[number];
export function problem(items: Match[]) {
  if (items.some((m) => !m.to)) return "请处理未匹配字段";
  const used = items.map((m) => m.to).filter((k) => k !== "@drop");
  return new Set(used).size === used.length
    ? ""
    : "多个旧字段不能合并到同一字段";
}
export function adapt(p: Plan, s: Workspace, mapping: Match[]) {
  const rule: Rule = JSON.parse(JSON.stringify(p.rule));
  const mapped = (name: string) => mapping.find((m) => m.label === name)!.to;
  rule.axes = rule.axes.map(mapped).filter((x) => x !== "@drop");
  if (p.left) rule.left = target(p.left, s)!.id;
  else if (rule.op !== "count") rule.left = mapped(rule.left);
  if (rule.timeField) rule.timeField = mapped(rule.timeField);
  if (p.right) rule.right = target(p.right, s)!.id;
  for (const c of criteria(rangeOf(rule))) c.field = mapped(c.field);
  return rule;
}
