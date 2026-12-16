import { operations, type ModelField } from "./datasets";
import { conditions, type Term, type Trial } from "./vocabulary";
export type TransferReport = {
  terms: Term[];
  issues: Record<string, string>;
  examples: Trial[];
};
export function describe(f: ModelField) {
  if (f.role === "number") return "度量 · " + operations[f.op];
  if (f.role === "day") return "日期 · 日";
  if (f.role === "month") return "日期 · 月";
  return "文本维度";
}
export function references(term: Term) {
  return [term.field, ...conditions(term).map((c) => c.field)];
}
export function matches(
  terms: Term[],
  old: ModelField[],
  fields: ModelField[],
) {
  const used = terms.flatMap(references);
  return old
    .filter((f) => used.includes(f.label))
    .map((f) => {
      const choices = fields.filter((n) => n.role === f.role);
      const same = fields.find((n) => n.label === f.label);
      const issue = !same
        ? "字段已改名或移除"
        : same.role !== f.role
          ? "角色已变化"
          : f.role === "number" && same.op !== f.op
            ? "默认聚合已变化"
            : "";
      return {
        field: f,
        choices,
        issue,
        target: issue ? "" : f.label,
        count: used.filter((k) => k === f.label).length,
      };
    });
}
