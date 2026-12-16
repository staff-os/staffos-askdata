import type { Choice } from "../datasets";
export type Row = { field: string; values: string[] };
export type IndicatorOption = {
  code: string;
  name: string;
  version: number;
  dependencies: string[];
};
export type IndicatorScope = { all: boolean; codes: string[] };
export type Rule = {
  alternatives?: Row[][];
  indicatorScope?: IndicatorScope;
  subject: string;
  enabled: boolean;
  expiresAt: string | null;
  rows: Row[];
  hidden: string[];
  masked: string[];
};
export type Subject = {
  key: string;
  name: string;
  code: string;
  organization: string;
  primary: string;
  verified: boolean;
};
export type GrantSource = {
  version: number;
  fields: import("../datasets").ModelField[];
  rules: Rule[];
  codes: string[];
};
export type Directory = {
  previous?: GrantSource;
  indicators: IndicatorOption[];
  canReadIndicators: boolean;
  peopleDirectory?: boolean;
  orgDirectory?: boolean;
  state: { version: number; revision: string; rules: Rule[] };
  readers: string[];
  history: {
    actor: string;
    time: string;
    id: string;
    version: number;
    before: Rule | null;
    batch?: { id: string; operation: string; count: number; reason: string };
    sourceVersion?: number;
    after: Rule;
  }[];
  options: Record<string, string[]>;
  rows: number;
};
export interface Outcome {
  source: string;
  reasons: string[];
  matched: number;
  decision: Trial["decision"];
}
export interface Impact {
  target: Subject;
  globalReason: string;
  minimum: number | null;
  personal: Rule | null;
  organization: Rule | null;
  before: Outcome;
  after: Outcome | null;
}
export function verdict(d: Pick<Trial["decision"], "enabled" | "rows">) {
  return !d.enabled
    ? "拒绝访问"
    : d.rows
      ? d.rows + " 行可见"
      : "允许访问，暂无可见行";
}
export function fieldEffect(report: Impact, label: string) {
  const decision = report.before.decision;
  if (!decision.enabled) return "不可访问";
  if (
    decision.hidden.includes(label) &&
    ![report.personal, report.organization].some((rule) =>
      rule?.hidden.includes(label),
    )
  )
    return "依赖隐藏";
  return mode(decision, label);
}
export type MemberRange = Pick<
  Trial["decision"],
  "enabled" | "rows" | "hidden" | "masked" | "metrics" | "terms"
> & { source: string; reasons: string[] };
export type MemberReport = {
  target: Subject;
  before: MemberRange;
  after: MemberRange;
  minimum: number | null;
  globalReason: string;
  added: number;
  removed: number;
};
export function memberChanges(
  { before, after }: Pick<MemberReport, "before" | "after">,
  labels: string[],
) {
  const state = (s: MemberRange, f: string) =>
    s.enabled ? mode(s, f) : "不可访问";
  const fields = labels.flatMap((name) => {
    const from = state(before, name),
      to = state(after, name);
    return from === to ? [] : [{ name, from, to }];
  });
  const changes = (category: string, a: string[], b: string[]) => [
    { title: category + "新增", items: b.filter((i) => !a.includes(i)) },
    { title: category + "收回", items: a.filter((i) => !b.includes(i)) },
  ];
  return {
    fields,
    definitions: [
      ...changes("指标", before.metrics, after.metrics),
      ...changes("术语", before.terms, after.terms),
    ].filter((d) => d.items.length),
  };
}
export interface Trial {
  members?: MemberReport[];
  rowMatches?: { matched: number; added: number }[];
  impact?: Impact;
  target: Subject;
  automatic: boolean;
  combined: string;
  stamp: string;
  decision: {
    enabled: boolean;
    rows: number;
    hidden: string[];
    masked: string[];
    dimensions: string[];
    samples: { labels: (string | null)[]; rows: number }[];
    metrics: string[];
    restrictions: { code: string; name: string; reason: string }[];
    terms: string[];
  };
}
export function blank(subject = "user-"): Rule {
  return {
    subject,
    enabled: true,
    expiresAt: null,
    rows: [],
    hidden: [],
    masked: [],
  };
}
export function status(r: Rule, now = Date.now()) {
  if (!r.enabled) return "已停用";
  if (r.expiresAt && Date.parse(r.expiresAt) <= now) return "已过期";
  return "生效中";
}
export function people(w: Directory) {
  const ids = new Set(w.state.rules.map((r) => r.subject));
  return [
    ...w.state.rules,
    ...w.readers
      .map((i) => "user-" + i)
      .filter((s) => !ids.has(s))
      .map(blank),
  ];
}
export function mode(r: Pick<Rule, "masked" | "hidden">, label: string) {
  return r.hidden.includes(label)
    ? "隐藏"
    : r.masked.includes(label)
      ? "脱敏"
      : "可见";
}
export function setMode(r: Rule, field: string, how: string) {
  r.hidden = r.hidden.filter((f) => f !== field);
  r.masked = r.masked.filter((f) => f !== field);
  if (how === "隐藏") r.hidden.push(field);
  if (how === "脱敏") r.masked.push(field);
}
export function indicatorSummary(r: Rule, options: IndicatorOption[] = []) {
  const scope = r.indicatorScope;
  if (!scope || scope.all) return "全部指标（含新增）";
  if (!scope.codes.length) return "禁用全部指标";
  return (
    "仅限 " +
    scope.codes
      .map((c) => options.find((o) => o.code === c)?.name || c)
      .join("、")
  );
}
export function missingDependencies(
  item: IndicatorOption,
  selected: string[],
  options: IndicatorOption[],
) {
  return item.dependencies
    .filter((c) => !selected.includes(c))
    .map((c) => options.find((o) => o.code === c)?.name || c);
}
export function rowGroups(r: Rule) {
  return [r.rows, ...(r.alternatives || [])];
}
export function validRows(r: Rule) {
  const groups = rowGroups(r);
  return (
    groups.length <= 8 &&
    groups.every(
      (group) =>
        (groups.length === 1 || group.length > 0) &&
        group.every((row) => row.values.length > 0),
    )
  );
}
export function rowSummary(r: Rule) {
  const groups = rowGroups(r);
  const phrase = (rows: Row[]) =>
    rows
      .map((row) => row.field + " ∈ " + (row.values.join("、") || "待选值"))
      .join(" 且 ");
  if (groups.length === 1) return phrase(r.rows) || "全部行";
  return groups.map((group) => "（" + phrase(group) + "）").join(" 或 ");
}
export function describe(r: Rule) {
  return [
    rowSummary(r),
    r.hidden.length ? "隐藏 " + r.hidden.join("、") : "",
    indicatorSummary(r),
    r.masked.length ? "脱敏 " + r.masked.join("、") : "",
  ]
    .filter(Boolean)
    .join(" · ");
}
export function signature(c: Choice) {
  return JSON.stringify([
    c.id,
    c.version,
    c.scope,
    c.vocabulary.id,
    c.indicators.id,
  ]);
}
