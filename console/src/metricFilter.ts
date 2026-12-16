export type Criterion = { field: string; value: string };
export type FilterGroup = {
  mode: "and" | "or";
  values: Criterion[];
  groups: FilterGroup[];
};
type Range = { condition: Criterion | null; predicate?: FilterGroup };
export function rangeOf(rule: Range): FilterGroup | undefined {
  return (
    rule.predicate ??
    (rule.condition
      ? { mode: "and", values: [rule.condition], groups: [] }
      : undefined)
  );
}
export function setRange(rule: Range, group: FilterGroup) {
  if (
    group.mode === "and" &&
    group.groups.length === 0 &&
    group.values.length === 1
  ) {
    rule.condition = group.values[0];
    delete rule.predicate;
  } else {
    rule.condition = null;
    rule.predicate = group;
  }
}
export function rangeText(group: FilterGroup): string {
  return [
    ...group.values.map(
      (v) => (v.field || "待选维度") + " = " + (v.value || "待填条件"),
    ),
    ...group.groups.map((g) => "（" + rangeText(g) + "）"),
  ].join(group.mode === "and" ? " 且 " : " 或 ");
}
export function rangeSize(group: FilterGroup): number {
  return (
    group.values.length + group.groups.reduce((sum, g) => sum + rangeSize(g), 0)
  );
}
export function alignRange(group: FilterGroup, axes: string[]): FilterGroup {
  return {
    ...group,
    values: group.values.map((v) =>
      axes.includes(v.field) ? v : { field: axes[0] || "", value: "" },
    ),
    groups: group.groups.map((g) => alignRange(g, axes)),
  };
}
