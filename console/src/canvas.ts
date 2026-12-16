import {
  ordered,
  type Group,
  type Rank,
  type Turn,
  type View,
  type Filter,
  setValues,
  valuesOf,
} from "./dialogue";
import type { Answer } from "./vocabulary";
import type { Choice } from "./datasets";

export type Chart = View | "card";
export type Seed = { turn: Turn; chart: Chart };
export type Entry = {
  id: string;
  series: string;
  title: string;
  state: string;
  time: string;
  version: number;
  revision: number;
  size: number;
  active: boolean;
  locked?: number;
  renewable?: boolean;
  owned: boolean;
  latest: boolean;
  reviewable: boolean;
};
type Display = Rank;
export function validLimit(n?: number | null) {
  return n == null || (Number.isInteger(n) && n >= 1 && n <= 100);
}
export function ranked(groups: Group[], display?: Display, expanded = false) {
  if (!display) return groups;
  const sorted = ordered(groups, display.order);
  return expanded || display.limit == null
    ? sorted
    : sorted.slice(0, display.limit);
}
export type Tile = {
  display?: Display;
  title: string;
  chart: Chart;
  width: number;
  drill: string;
  levels?: string[];
};
export type Result = Tile & {
  origin: string;
  intent: Turn["intent"];
  answer: Answer;
  detail?: Pick<Answer, "group" | "groups"> | null;
};
export type VersionChange = {
  index: number;
  name: string;
  version: number;
  current: string;
  latest: number;
};
export type CascadeMode = "path" | "mutual";
export type Guide = {
  temporal?: "day" | "month" | null;
  parents: string[];
  restricted: string[];
  full: string[];
};
export function cascade(mode: CascadeMode, path: Filter[]) {
  const dates = path.filter((c) => c.through);
  const extra = path.filter((c) => c.also?.length);
  return {
    mode,
    order: path.map((c) => c.field),
    ...(dates.length
      ? { through: Object.fromEntries(dates.map((c) => [c.field, c.through])) }
      : {}),
    ...(extra.length
      ? { also: Object.fromEntries(extra.map((c) => [c.field, c.also])) }
      : {}),
  };
}
export function options(values: string[], keyword: string, selected?: string) {
  const key = keyword.trim().toLowerCase();
  return key
    ? values.filter((v) => v === selected || v.toLowerCase().includes(key))
    : values;
}
export type Output = {
  guides: Record<string, Guide>;
  changes?: VersionChange[];
  state?: string;
  controls: Record<string, string[]>;
  widgets: Result[];
};
export type Input = Tile & { turn?: string; board?: string; index?: number };
export type Editor = Input & { intent: Turn["intent"] };
export type Draft = {
  upgrade?: boolean;
  title: string;
  base?: string;
  widgets: Editor[];
};
export const charts = {
  card: "指标卡",
  bar: "柱形图",
  line: "折线图",
  table: "表格",
};
export function selection(d: Choice) {
  return {
    id: d.id,
    version: d.version,
    filter: "",
    value: "",
    scope: d.scope,
    vocabulary: d.vocabulary.id,
    indicators: d.indicators.id,
  };
}
export function tile(turn: Turn, chart: Chart = "bar"): Editor {
  const q = turn.intent.query;
  return {
    intent: { query: q, filters: turn.intent.filters },
    ...(q.group && chart !== "card" && turn.intent.rank
      ? { display: { ...turn.intent.rank } }
      : {}),
    turn: turn.id,
    title: q.measure,
    chart: q.group ? chart : "card",
    width: q.column ? 12 : q.group ? 6 : 4,
    drill: "",
  };
}
export function start(title: string, id: string, widgets: Result[]): Draft {
  return {
    title,
    base: id,
    widgets: widgets.map(
      ({ title, chart, width, drill, levels, intent, display }, index) => ({
        title,
        chart,
        width,
        drill,
        ...(drill && levels?.length ? { levels: [...levels] } : {}),
        display: display ? { ...display } : undefined,
        intent,
        board: id,
        index,
      }),
    ),
  };
}
export function payload(draft: Draft) {
  return {
    title: draft.title.trim(),
    base: draft.base,
    ...(draft.upgrade && draft.base ? { upgrade: true } : {}),
    widgets: draft.widgets.map(
      ({
        turn,
        board,
        index,
        title,
        chart,
        width,
        drill,
        levels,
        display,
      }): Input => ({
        turn,
        board,
        index,
        title: title.trim(),
        chart,
        width,
        drill,
        ...(drill && levels?.length ? { levels: [...levels] } : {}),
        ...(chart !== "card" && display
          ? {
              display: {
                order: display.order,
                limit: display.limit ?? undefined,
              },
            }
          : {}),
      }),
    ),
  };
}
export function shelf(entries: Entry[], search: string, scope: string) {
  const result = new Map<string, Entry>();
  for (const x of entries) {
    if (
      !x.title.toLowerCase().includes(search.trim().toLowerCase()) ||
      (scope === "mine" && !x.owned) ||
      (scope === "shared" && x.state !== "已共享") ||
      (scope === "review" && !x.reviewable)
    )
      continue;
    if ((result.get(x.series)?.revision ?? 0) < x.revision)
      result.set(x.series, x);
  }
  return [...result.values()].sort((a, b) => b.time.localeCompare(a.time));
}
export function axes(d: Choice, widgets: Editor[]) {
  return d.fields
    .filter((f) => f.role !== "number" && !d.masked?.includes(f.label))
    .map((f) => f.label)
    .filter((field) =>
      widgets.every((w) => {
        const metric = d.indicators.items.find(
          (p) => p.rule.name === w.intent.query.measure,
        );
        return !metric || metric.rule.axes.includes(field);
      }),
    );
}
export function change(
  path: Filter[],
  field: string,
  value: string | string[],
  mode: CascadeMode = "path",
) {
  const picked = Array.isArray(value) ? value : value ? [value] : [];
  const at = path.findIndex((c) => c.field === field);
  const keep = mode === "path" && at >= 0 ? path.slice(0, at) : path;
  return setValues(keep, field, picked, false);
}
export function withPeriod(path: Filter[], period: Filter, mode: CascadeMode) {
  const at = path.findIndex((c) => c.field === period.field);
  if (at < 0) return [...path, period];
  if (mode === "path") return [...path.slice(0, at), period];
  return path.map((c, i) => (i === at ? period : c));
}
export function sameValues(
  filter: Filter | undefined,
  values: string[],
  through?: string,
) {
  if (filter?.through !== through) return false;
  const prev = valuesOf(filter);
  return prev.length === values.length && prev.every((v) => values.includes(v));
}
export function filters(path: Filter[]) {
  return Object.fromEntries(path.map((c) => [c.field, c.value]));
}
