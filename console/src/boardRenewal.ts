import type { Result } from "./canvas";
import type { ModelField } from "./datasets";
import { summary } from "./dialogue";

export type Column = {
  label: string;
  role: string;
  uses: string[];
  values: string[];
};
export type Source = {
  columns: Column[];
  options: Record<string, string[]>;
  before: Result[];
};
export type Binding = {
  field: string;
  next: string;
  replacements: { old: string; next: string }[];
};
export function match(c: Column, source: Source, next: string): Binding {
  const options = new Set(source.options[next] || []);
  return {
    field: c.label,
    next,
    replacements: c.values
      .filter((v) => !options.has(v))
      .map((old) => ({ old, next: "" })),
  };
}
export function defaults(source: Source, fields: ModelField[]) {
  return source.columns.map((c) =>
    match(
      c,
      source,
      fields.some((f) => f.label === c.label && f.role === c.role)
        ? c.label
        : "",
    ),
  );
}
export function issue(col: Column, row: Binding, bindings: Binding[]) {
  if (!row.next) return "请选择新版字段";
  if (bindings.some((b) => b.field !== row.field && b.next === row.next))
    return "字段重复";
  const used = new Set(
    col.values.filter((v) => !row.replacements.some((r) => r.old === v)),
  );
  for (const value of row.replacements) {
    if (!value.next) return "请补齐条件值";
    if (used.has(value.next)) return "条件值重复";
    used.add(value.next);
  }
  return "";
}
export function transfer(rows: Binding[]) {
  return {
    mapping: Object.fromEntries(rows.map((r) => [r.field, r.next])),
    values: Object.fromEntries(
      rows
        .filter((r) => r.replacements.length)
        .map((r) => [
          r.field,
          Object.fromEntries(r.replacements.map((v) => [v.old, v.next])),
        ]),
    ),
  };
}
export function description(w: Result) {
  return summary({
    intent: {
      ...w.intent,
      query: { ...w.intent.query, op: w.answer.op },
      rank: w.display ?? undefined,
    },
  });
}
export function changed(a: Result, b: Result) {
  return (
    description(a) !== description(b) ||
    a.drill !== b.drill ||
    JSON.stringify(a.levels ?? []) !== JSON.stringify(b.levels ?? []) ||
    a.answer.total !== b.answer.total ||
    a.answer.rows !== b.answer.rows ||
    JSON.stringify(a.answer.groups) !== JSON.stringify(b.answer.groups) ||
    JSON.stringify(a.answer.cross) !== JSON.stringify(b.answer.cross) ||
    a.answer.calculation?.plan.id !== b.answer.calculation?.plan.id
  );
}
