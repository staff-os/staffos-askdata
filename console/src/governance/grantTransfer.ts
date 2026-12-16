import type { ModelField } from "../datasets";
import { rowGroups, type GrantSource, type Rule } from "./scopes";
export const drop = "@drop";
export type GrantPreview = {
  entries: { rule: Rule; matched: number }[];
  hidden: string[];
  stamp: string;
};
export function mapFields(old: GrantSource, fields: ModelField[]) {
  const restrictions = new Map<string, Set<string>>();
  for (const rule of old.rules)
    for (const group of rowGroups(rule))
      for (const row of group) {
        let set = restrictions.get(row.field);
        if (!set) {
          set = new Set();
          restrictions.set(row.field, set);
        }
        for (const value of row.values) set.add(value);
      }
  return old.fields.map((field) => {
    const choices = fields.filter((f) => f.role === field.role);
    const target = choices.some((f) => f.label === field.label)
      ? field.label
      : "";
    const required = [...(restrictions.get(field.label) ?? [])];
    return {
      field,
      choices,
      target,
      required,
      hidden: old.rules.filter((r) => r.hidden.includes(field.label)).length,
      masked: old.rules.filter((r) => r.masked.includes(field.label)).length,
    };
  });
}
export type FieldPair = ReturnType<typeof mapFields>[number];
export function fieldIssue(pairs: FieldPair[]) {
  const seen = new Set<string>();
  for (const p of pairs) {
    if (!p.target || (p.target === drop && p.required.length))
      return "请匹配「" + p.field.label + "」";
    if (p.target === drop) continue;
    if (seen.has(p.target)) return "多个旧字段不能同时对应「" + p.target + "」";
    seen.add(p.target);
  }
  return "";
}
export function missingValues(
  pairs: FieldPair[],
  options: Record<string, string[]>,
) {
  return pairs.flatMap(({ required, field, target }) => {
    if (!target || !required.length) return [];
    const choices = options[target] ?? [];
    const allowed = new Set(choices);
    return required
      .filter((v) => !allowed.has(v))
      .map((old) => ({ field: field.label, target, old, choices, value: "" }));
  });
}
export type Missing = ReturnType<typeof missingValues>[number];
export function replacements(rows: Missing[]) {
  const values = new Map<string, [string, string][]>();
  for (const { field, old, value } of rows) {
    if (!values.has(field)) values.set(field, []);
    values.get(field)!.push([old, value]);
  }
  return Object.fromEntries(
    [...values].map(([k, entries]) => [k, Object.fromEntries(entries)]),
  );
}
