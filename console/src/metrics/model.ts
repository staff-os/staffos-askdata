import type { Catalog } from "../api";
import {
  blank,
  type Entry,
  type Term,
  type Book,
  type Trial,
} from "../semantics/book";
export type { Entry, Term, Book };
export interface Preview extends Trial {
  components: Trial["rows"];
  dimensions: string[];
}
export interface ChartUse {
  title: string;
  metrics?: string[];
  revision: number;
}
export const labels: Record<string, string> = {
  region: "区域",
  channel: "渠道",
  month: "月份",
  total: "合计",
};
export const dimensions = ["region", "channel", "month"];
export const signs: Record<string, string> = {
  ratio: "÷",
  add: "＋",
  subtract: "−",
  reference: "",
  alias: "",
};
export function start(rate = false): Term {
  const term = {
    ...blank("销售"),
    operation: "reference",
    left: "paid",
    dimensions: [...dimensions],
  };
  if (!rate) return term;
  return {
    ...term,
    key: "refund_ratio",
    name: "退款率",
    domain: "销售/售后",
    objectName: "收退事件",
    owner: "销售运营",
    aliases: ["退款占比"],
    left: "refund",
    right: "paid",
    operation: "ratio",
    description: "成功退款金额占实收金额的比例，实收为零时无值。",
    example: "退款率按区域",
    counterexample: "退货件数",
  };
}
export function operands(r: Term) {
  return r.operation === "alias" || r.operation === "reference"
    ? [r.left]
    : [r.left, r.right || ""];
}
export function axes(v?: Entry): string[] {
  if (!v) return dimensions;
  return (
    v.dimensions ??
    common(v.dependencies || []).filter(
      (d) => !v.rule.dimensions || v.rule.dimensions.includes(d),
    )
  );
}
export function common(nodes: (Entry | undefined)[]) {
  const all = nodes.map(axes);
  return dimensions.filter((x) => all.every((fields) => fields.includes(x)));
}
export function percentage(v?: Entry): boolean {
  if (!v) return false;
  if (v.unit) return v.unit === "%";
  return (
    v.rule.operation === "ratio" ||
    (["alias", "reference"].includes(v.rule.operation) &&
      percentage(v.dependencies?.[0]))
  );
}
export function category(v: Entry) {
  return v.state === "基础口径"
    ? v.id === "net"
      ? "复合指标"
      : "原子指标"
    : v.rule.operation === "reference"
      ? "引用指标"
      : "复合指标";
}
export function formula(rule: Term, c: Catalog, entry?: Entry) {
  if (entry?.state === "基础口径") return rule.description;
  function name(key: string) {
    const frozen = entry?.dependencies?.find((v) => v.rule.key === key);
    return frozen
      ? frozen.rule.name + " v" + frozen.version
      : c.metrics[key]?.[0] || key || "未选择";
  }
  return (
    operands(rule)
      .map(name)
      .join(" " + signs[rule.operation] + " ") +
    (rule.condition ? " · " + rule.condition.value : "")
  );
}
export function downstream(key: string, active: Entry[]) {
  function uses(e: Entry): boolean {
    return operands(e.rule).includes(key) || !!e.dependencies?.some(uses);
  }
  return active.filter((e) => e.rule.key !== key && uses(e));
}
export function changes(r: Term, old: Term, c: Catalog) {
  const values = (t: Term) => [
    t.name,
    t.domain,
    t.description,
    formula(t, c),
    t.owner,
    t.aliases.join("、"),
    (t.dimensions ?? dimensions).map((k) => labels[k]).join("、") || "仅合计",
    t.objectName,
  ];
  const a = values(old),
    b = values(r);
  return [
    "名称",
    "业务域",
    "定义",
    "计算公式",
    "责任人",
    "同义词",
    "适用维度",
    "业务对象",
  ]
    .map((label, i) => ({ label, from: a[i], to: b[i] }))
    .filter((x) => x.from !== x.to);
}
