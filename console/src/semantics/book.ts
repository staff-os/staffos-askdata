import type { Catalog } from "../api";
import type { Result } from "../result";

export interface Term {
  dimensions?: string[] | null;
  key: string;
  name: string;
  domain: string;
  owner: string;
  aliases: string[];
  objectName: string;
  description: string;
  field: string;
  left: string;
  operation: string;
  right: string | null;
  condition: { field: string; value: string } | null;
  example: string;
  counterexample: string;
}
export interface Entry {
  unit?: string;
  dimensions?: string[];
  id: string;
  rule: Term;
  state: string;
  version: number;
  submitted?: string;
  reviewed?: string;
  author?: number;
  reviewer?: string;
  origin?: {
    batch: string;
    column: string;
    columns?: Record<string, string>;
    exact?: boolean;
    digest: string;
  };
  dependencies?: Entry[];
  restoredFrom?: string;
}
export interface Book {
  manager: boolean;
  active: Entry[];
  versions: Entry[];
  blocked: string[];
  disabled?: string[];
  mine?: string[];
  metricDrafts?: { rule: Term; saved: string }[];
  drafts?: { rule: Term; saved: string }[];
}
export interface Trial extends Result {
  previous?: Entry;
  conflicts: string[];
  stamp: string;
  origin: NonNullable<Entry["origin"]>;
}
export function blank(domain = ""): Term {
  return {
    key: "",
    name: "",
    domain,
    aliases: [],
    owner: "",
    objectName: "收退事件",
    description: "",
    field: "cents",
    left: "net",
    operation: "alias",
    right: null,
    condition: null,
    example: "",
    counterexample: "",
  };
}
export function basics(c: Catalog): Entry[] {
  return [
    [
      "net",
      "净额",
      "销售运营",
      "上周净销售额按区域",
      "毛利或未扣退款的收款金额",
    ],
    [
      "paid",
      "实收，收款金额",
      "财务核算",
      "上周实收按区域",
      "扣除退款后的净销售额",
    ],
    ["refund", "退款", "售后运营", "上周退款是多少", "尚未完成的退款申请"],
  ]
    .filter(([key]) => c.metrics[key])
    .map(([key, words, owner, example, counterexample]) => ({
      id: key,
      state: "基础口径",
      version: 1,
      rule: {
        ...blank("销售"),
        key,
        left: key,
        name: c.metrics[key][0],
        description: c.metrics[key][1],
        aliases: words.split("，"),
        owner,
        example,
        counterexample,
      },
    }));
}
export function tree(entries: Entry[]) {
  const result = new Map<string, number>();
  for (const { rule } of entries) {
    const parts = rule.domain?.split("/") ?? [];
    parts.forEach((_, i) => {
      const path = parts.slice(0, i + 1).join("/");
      if (path) result.set(path, (result.get(path) || 0) + 1);
    });
  }
  return [...result.entries()].sort(([a], [b]) => a.localeCompare(b, "zh-CN"));
}
export function matches(r: Term, domain: string, q: string) {
  return (
    (!domain || r.domain === domain || r.domain?.startsWith(domain + "/")) &&
    [r.name, r.key, ...r.aliases].some((x) =>
      x.toLowerCase().includes(q.toLowerCase()),
    )
  );
}
export function differences(r: Term, before?: Term) {
  const fields: Partial<Record<keyof Term, string>> = {
    domain: "业务域",
    name: "术语名称",
    aliases: "同义词",
    description: "业务定义",
    objectName: "业务对象",
    left: "引用口径",
    condition: "生效条件",
    owner: "责任人",
    example: "例句",
    counterexample: "反例",
  };
  function show(t: Term, k: keyof Term) {
    const value = t[k];
    return (
      (Array.isArray(value)
        ? value.join("、")
        : typeof value === "object"
          ? value?.value
          : value) || "—"
    );
  }
  return before
    ? (Object.keys(fields) as (keyof Term)[])
        .filter((k) => show(r, k) !== show(before, k))
        .map((k) => ({
          label: fields[k],
          from: show(before, k),
          to: show(r, k),
        }))
    : [];
}
export function impact(records: Entry[], term: Term) {
  function direct({ rule }: Entry) {
    return (
      rule.domain === term.domain &&
      rule.objectName === term.objectName &&
      rule.field === term.field
    );
  }
  function uses(v: Entry): boolean {
    return direct(v) || !!v.dependencies?.some(uses);
  }
  const unique = new Map<string, string>();
  for (const v of records.filter(uses)) {
    if (!unique.has(v.rule.key) || direct(v))
      unique.set(v.rule.key, direct(v) ? "直接" : "间接");
  }
  return [...unique].map(([key, type]) => ({ key, type }));
}
export function date(t?: string) {
  return t
    ? new Date(t).toLocaleString("zh-CN", {
        hour12: false,
        timeZone: "Asia/Shanghai",
      })
    : "";
}
