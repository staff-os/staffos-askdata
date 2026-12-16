import { rangeOf, rangeText, type FilterGroup } from "./metricFilter";
import type { ModelField } from "./datasets";
export const ops = {
  sum: "合计",
  firstAt: "最早时点合计",
  lastAt: "最晚时点合计",
  avgAt: "逐期合计平均",
  avg: "平均",
  min: "最小",
  max: "最大",
  count: "记录数",
  nonempty: "非空计数",
  distinct: "去重计数",
  filter: "附加条件",
  add: "加法",
  subtract: "减法",
  divide: "相除",
  percent: "占比",
};
export type Op = keyof typeof ops;
export type Kind = "基础" | "衍生" | "复合";
export type Validity = { start: string; end: string };
export function periodText(r: Rule) {
  const v = r.validity;
  if (!v?.start && !v?.end) return "审批后长期有效";
  return (
    (v.start?.replace("T", " ") || "审批通过") +
    " 至 " +
    (v.end?.replace("T", " ") || "长期")
  );
}
export function statusAt(r: Rule, at: string) {
  const v = r.validity;
  if (v?.end && v.end <= at) return "已到期";
  if (v?.start && v.start > at) return "待生效";
  return "生效中";
}
export function warning(r: Rule, at: string, old?: Plan) {
  const v = r.validity;
  if (v?.start && v.end && v.end <= v.start) return "失效时间必须晚于生效时间";
  if (v?.end && v.end <= at) return "失效时间已过，请调整后试算";
  if (v?.start && v.start > at) {
    if (!old) return "生效前暂不提供此指标。";
    const end = old.rule.validity?.end;
    if (end && end < v.start)
      return (
        "旧版将在 " + end.replace("T", " ") + " 到期，至新版生效前将暂停供数。"
      );
    return "生效前继续使用 " + label(old) + "，到点后下一次查询采用新版。";
  }
  return "复核通过后立即生效。";
}
export function readAliases(input: string) {
  return input
    .split(/[；;，,、\n]/)
    .map((s) => s.trim())
    .filter(Boolean);
}
export type Rule = {
  timeField?: string;
  aliases?: string[];
  validity?: Validity;
  code: string;
  name: string;
  description: string;
  domain: string;
  owner: string;
  unit: string;
  scale: number;
  op: Op;
  left: string;
  right: string;
  condition: { field: string; value: string } | null;
  predicate?: FilterGroup;
  axes: string[];
};
export type Plan = {
  rule: Rule;
  id: string;
  version: number;
  left: Plan | null;
  right: Plan | null;
};
export type Directory = { id: string; items: Plan[] };
export function atTime(op: Op) {
  return op === "firstAt" || op === "lastAt" || op === "avgAt";
}
export type Moment = {
  name: string;
  field: string;
  op: "firstAt" | "lastAt" | "avgAt";
  periods?: {
    used: number;
    observed: number;
    sum: string | null;
    samples: { time: string; valid: number; sum: string | null }[];
  };
  time: string | null;
  eligible: number;
  undated: number;
  selected: number;
  valid: number;
};
export function momentText(p: Moment) {
  if (!p.periods) return p.time || "无可用时间";
  return p.periods.used ? "按 " + p.periods.used + " 期平均" : "无有效期次";
}
export type Line = {
  moments?: Moment[];
  tally?: { present: number; distinct: number };
  label: string | null;
  value: string | null;
  left: string | null;
  right: string | null;
  rows: number;
  note: string;
};
export type Report = { group: string; total: Line; groups: Line[] };
export function countBreakdown(report: Report) {
  const tally = report.total.tally;
  if (!tally) return;
  return {
    ...tally,
    missing: report.total.rows - tally.present,
    repeated: tally.present - tally.distinct,
    groupSum: report.groups.reduce(
      (sum, line) => sum + (line.tally?.distinct ?? 0),
      0,
    ),
  };
}
export function dimensionCount(op: Op) {
  return op === "distinct" || op === "nonempty";
}
export type Effect = {
  code: string;
  name: string;
  version: number;
  unit: string;
  scheduled: boolean;
  paths: string[];
  before: Line;
  after: Line | null;
  delta: string | null;
  reason: string;
};
export type Impact = {
  baseline: {
    version: number;
    name: string;
    unit: string;
    op: Op;
    total: Line;
  } | null;
  effects: Effect[];
};
export function effectState(effect: Pick<Effect, "after" | "delta">) {
  if (!effect.after) return "需调整";
  if (effect.delta == null) return "缺值";
  return /^0(?:\.0+)?$/.test(effect.delta) ? "无变化" : "数值变化";
}
export function differenceText(effect: Pick<Effect, "delta" | "unit">) {
  const value = effect.delta;
  if (value == null) return "—";
  const sign = /^0(?:\.0+)?$/.test(value) || value.startsWith("-") ? "" : "+";
  return sign + value + " " + (effect.unit === "%" ? "个百分点" : effect.unit);
}
export type Transfer = { version: number; id: string };
export type Previous = { version: number; fields: ModelField[]; items: Plan[] };
export type Preview = {
  priorTotal?: Line;
  plan: Plan;
  stamp: string;
  report: Report;
  impact: Impact;
};
export type Ticket = {
  id: string;
  author: string;
  time: string;
  form: {
    transfer?: Transfer;
    base: string;
    rule: Rule;
    origin: string;
    group: string;
  };
  state: string;
  reason: string | null;
  report: Report | null;
  impact?: Impact | null;
  plan: Plan | null;
  reviewed: string | null;
};
export type Workspace = {
  previous?: Previous;
  registered?: Directory;
  asOf?: string;
  options?: Record<string, string[]>;
  edit: boolean;
  version: number;
  live: Directory;
  drafts?: Ticket[];
  pending?: Ticket[];
  history?: Ticket[];
};
export const types: Kind[] = ["基础", "衍生", "复合"];
export function kind(op: Op): Kind {
  return op === "filter"
    ? "衍生"
    : ["add", "subtract", "divide", "percent"].includes(op)
      ? "复合"
      : "基础";
}
export function fresh(fields: ModelField[]): Rule {
  const measure = fields.find((f) => f.role === "number");
  return {
    code: "",
    name: "",
    description: "",
    domain: "",
    owner: "",
    unit: measure ? "" : "条",
    scale: measure ? 2 : 0,
    op: measure ? "sum" : "count",
    left: measure?.label || "记录数",
    right: "",
    axes: fields.filter((f) => f.role !== "number").map((f) => f.label),
    condition: null,
  };
}
export function axes(fields: ModelField[], a?: Plan | null, b?: Plan | null) {
  return fields
    .filter((f) => f.role !== "number")
    .map((f) => f.label)
    .filter(
      (label) =>
        (!a || a.rule.axes.includes(label)) &&
        (!b || b.rule.axes.includes(label)),
    );
}
export function includes(p: Plan | null, code: string): boolean {
  return (
    !!p &&
    (p.rule.code === code || includes(p.left, code) || includes(p.right, code))
  );
}
export function label(p?: Plan | null) {
  return p ? p.rule.name + " v" + p.version : "待选择";
}
export function formula(r: Rule, a?: Plan | null, b?: Plan | null) {
  if (r.op === "filter") {
    const scope = rangeOf(r);
    return label(a) + " · " + (scope ? rangeText(scope) : "待设置条件");
  }
  if (atTime(r.op))
    return (
      (r.left || "待选择") +
      " · " +
      ops[r.op] +
      "（按" +
      (r.timeField || "待选择时间") +
      "）"
    );
  if (kind(r.op) === "基础")
    return r.op === "count"
      ? "记录数"
      : (r.left || "待选择") + " · " + ops[r.op];
  return (
    label(a) +
    { add: " + ", subtract: " − ", divide: " ÷ ", percent: " ÷ " }[
      r.op as "add" | "subtract" | "divide" | "percent"
    ] +
    label(b) +
    (r.op === "percent" ? " × 100%" : "")
  );
}
export function explain(p: Plan) {
  return formula(p.rule, p.left, p.right);
}
export function diff(old: Plan, next: Plan) {
  const digest = (p: Plan): Record<string, string> => ({
    名称: p.rule.name,
    同义词: p.rule.aliases?.join("、") || "无",
    业务定义: p.rule.description,
    分类: p.rule.domain,
    责任人: p.rule.owner,
    有效期: periodText(p.rule),
    公式: explain(p),
    单位: p.rule.unit,
    小数位: String(p.rule.scale),
    维度: p.rule.axes.join("、") || "仅总计",
  });
  const x = digest(old),
    y = digest(next);
  return Object.keys(x)
    .filter((k) => x[k] !== y[k])
    .map((k) => ({ key: k, old: x[k], now: y[k] }));
}
