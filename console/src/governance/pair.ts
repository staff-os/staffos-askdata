import { mode, type Subject, type MemberRange } from "./scopes";
export type Person = {
  target: Subject;
  globalReason: string;
  minimum: number | null;
  range: MemberRange;
  dependentHidden: string[];
};
export type Pair = {
  left: Person;
  right: Person;
  leftOnly: number;
  rightOnly: number;
  common: number;
};
export type PairResult = {
  comparison: Pair;
  checkedAt: string;
  definitions: boolean;
};
export type Category = "字段" | "指标" | "术语";
export type Difference = {
  category: Category;
  name: string;
  left: string;
  right: string;
};
function field(p: Person, name: string) {
  if (!p.range.enabled) return "不可访问";
  if (p.dependentHidden.includes(name)) return "依赖隐藏";
  return mode(p.range, name);
}
export function ledger(data: PairResult, fields: string[]): Difference[] {
  const { left, right } = data.comparison;
  const result: Difference[] = fields.map((name) => ({
    category: "字段",
    name,
    left: field(left, name),
    right: field(right, name),
  }));
  if (data.definitions) {
    for (const key of ["metrics", "terms"] as const) {
      const a = new Set(left.range[key]),
        b = new Set(right.range[key]);
      const status = (p: Person, set: Set<string>, name: string) =>
        !p.range.enabled ? "不可访问" : set.has(name) ? "可用" : "不可用";
      for (const name of new Set([...a, ...b])) {
        result.push({
          category: key === "terms" ? "术语" : "指标",
          name,
          left: status(left, a, name),
          right: status(right, b, name),
        });
      }
    }
  }
  return result;
}
export function filterLedger(
  rows: Difference[],
  category: Category | "全部",
  diff: boolean,
  q: string,
) {
  const key = q.trim().toLowerCase();
  return rows.filter(
    (r) =>
      (category === "全部" || category === r.category) &&
      (!diff || r.left !== r.right) &&
      r.name.toLowerCase().includes(key),
  );
}
export function explainRows(p: Pair) {
  const a = p.left.range,
    b = p.right.range;
  if (!a.enabled || !b.enabled)
    return !a.enabled && !b.enabled ? "两人均被拒绝访问" : "一方被拒绝访问";
  if (!a.rows && !b.rows) return "两人均获准访问，但当前都没有可见记录";
  if (!p.leftOnly && !p.rightOnly) return "两人可见的记录相同";
  if (a.rows === b.rows) return "可见行数相同，实际记录不同";
  return p.common ? "两人可见的记录部分重合" : "两人没有共同可见的记录";
}
