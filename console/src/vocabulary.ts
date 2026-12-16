import type { ModelField, Op } from "./datasets";
export type Guide = { owner: string; question: string; counterexample: string };
export type Trial = {
  name: string;
  question: string;
  word: string;
  measure: string;
  op: Op | "count";
  group: string;
  rows: number;
  total: string | null;
};
export type Term = {
  guide?: Guide;
  name: string;
  aliases: string[];
  domain: string;
  objectName: string;
  description: string;
  field: string;
  condition: Fixed | null;
  additional?: Fixed[];
};
export type Book = { id: string; version: number; terms: Term[] };
type Cell = { label: string | null; rows: number; value: string | null };
export type Cross = { field: string; columns: (Cell & { cells: Cell[] })[] };
export type Answer = {
  cross?: Cross;
  measure: string;
  op: Op | "count" | "metric";
  calculation?: Pick<import("./indicators").Preview, "plan" | "report">;
  group: string;
  total: string | null;
  rows: number;
  version: number;
  groups: Cell[];
  hits: { word: string; term: Term }[];
};
export type Replay = { answer: Answer | null; error: string | null };
export type Comparison = {
  id: string;
  prior: string;
  published: string;
  question: string;
  terms: Term[];
  active: Replay;
  target: Replay;
  stamp: string;
};
export function replayValue(result: Replay) {
  if (!result.answer) return result.error || "无法重算";
  return result.answer.total ?? "无有效数值";
}
export type Ticket = {
  examples?: Trial[];
  recovery?: {
    source: string;
    published: string;
    reason: string;
    active: Replay;
  } | null;
  id: string;
  author: string;
  time: string;
  form: { terms: Term[]; question: string };
  sample: Answer | null;
  state: string;
  reason: string | null;
  reviewer: string | null;
  reviewed: string | null;
};
export type ImpactValue = { value: string | null; rows: number };
export type ImpactChange = {
  axis: {
    kind: "row" | "column" | "cell";
    row: string | null;
    column: string | null;
  };
  before: ImpactValue | null;
  after: ImpactValue | null;
  delta: string | null;
};
export type Impact = {
  version: number;
  error: string | null;
  before:
    | (Pick<Answer, "measure" | "op" | "group" | "total" | "rows"> & {
        column: string | null;
      })
    | null;
  sameMeasure: boolean;
  sameAxes: boolean;
  delta: string | null;
  changes: ImpactChange[];
};
export type Workspace = {
  pendingImpact?: Impact;
  prior?: string;
  lineage?: import("./lineage").Lineage;
  options?: Record<string, string[]>;
  version: number;
  edit: boolean;
  live: Book;
  pending?: Ticket;
  draft?: Ticket;
  previous?: Book;
  previousFields?: ModelField[];
  previousVersion?: number;
  history?: Ticket[];
};
export function fresh(fields: ModelField[], last?: Term): Term {
  return {
    name: "",
    aliases: [],
    domain: last?.domain || "",
    objectName: last?.objectName || "",
    description: "",
    field: fields[0]?.label || "",
    condition: null,
  };
}
export function example(term: Term, fields: ModelField[]) {
  if (term.guide?.question.trim()) return term.guide.question;
  return fields.find((f) => f.label === term.field)?.role === "number"
    ? term.name + "是多少"
    : "按" + term.name + "统计记录数";
}
export type Fixed = { field: string; value: string; also?: string[] };
export function groupValues(c: Fixed) {
  return [c.value, ...(c.also ?? [])];
}
export function fixedText(c: Fixed) {
  return (
    c.field +
    (c.also?.length
      ? " 属于 " +
        groupValues(c)
          .map((v) => "「" + v + "」")
          .join("或")
      : " = " + c.value)
  );
}
export function slots(t: Term) {
  return conditions(t).flatMap((c) =>
    groupValues(c).map((value, i) => ({ field: c.field, value, extra: i > 0 })),
  );
}
export function conditions(t: Term) {
  return t.condition ? [t.condition, ...(t.additional ?? [])] : [];
}
export function assignConditions(t: Term, items: Fixed[]) {
  t.condition = items[0] ?? null;
  if (items.length > 1) t.additional = items.slice(1);
  else delete t.additional;
}
export function rule(term: Term) {
  const list = conditions(term);
  return (
    term.field + (list.length ? " · " + list.map(fixedText).join(" 且 ") : "")
  );
}
export function matching(t: Term, s: string) {
  return [
    t.name,
    t.field,
    t.objectName,
    t.domain,
    t.guide?.owner ?? "",
    ...slots(t).map((c) => c.value),
    ...t.aliases,
  ].some((v) => v.toLowerCase().includes(s.trim().toLowerCase()));
}
export function different(before: Term[], after: Term[]) {
  const lookup = (t: Term) => [
    t.field,
    t.domain,
    t.objectName,
    t.description,
    t.guide?.owner,
    t.guide?.question,
    t.guide?.counterexample,
    t.aliases,
    conditions(t).map((c) => [c.field, ...groupValues(c)]),
  ];
  return [...new Set([...after, ...before].map((t) => t.name))].flatMap(
    (name) => {
      const old = before.find((t) => t.name === name),
        current = after.find((t) => t.name === name);
      if (
        old &&
        current &&
        JSON.stringify(lookup(old)) === JSON.stringify(lookup(current))
      )
        return [];
      return [
        {
          name,
          old,
          current,
          status: !old ? "新增" : !current ? "移除" : "修改",
        },
      ];
    },
  );
}
