export type Counts = {
  missing: number;
  distinct: number;
  singletons: number;
  duplicateGroups: number;
  extra: number;
  candidate: boolean;
};
export type Field = {
  name: string;
  type: string;
  primary: boolean;
  nulls: number;
  blanks: number;
  counts: Counts;
};
export type Report = {
  checkedAt: string;
  rows: number;
  fields: Field[];
  key: Counts | null;
};

export function completeness(rows: number, missing: number) {
  if (!rows) return "—";
  if (!missing) return "100%";
  if (missing === rows) return "0%";
  const n = (100 * (rows - missing)) / rows;
  return n > 99.9 ? "<100%" : n < 0.1 ? "<0.1%" : n.toFixed(1) + "%";
}

export function matches(field: Field, keyword: string, filter: string) {
  if (!field.name.toLowerCase().includes(keyword.trim().toLowerCase()))
    return false;
  const c = field.counts;
  switch (filter) {
    case "缺失":
      return c.missing > 0;
    case "重复":
      return c.extra > 0;
    case "候选":
      return c.candidate;
    default:
      return true;
  }
}
