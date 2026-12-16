import { conditions, fixedText, type Term } from "./vocabulary";
import type { Op } from "./datasets";

export type TraceField = {
  label: string;
  role: string;
  op?: Op;
  source?: string;
  column?: string;
  type?: string;
  formula?: string;
  dependencies: string[];
};
export type Origin = {
  id: string;
  identity?: { name: string; object: string };
  frozen: boolean;
  revision: number;
  currentRevision?: number;
  paused: boolean;
  parent?: string;
  pairs: { left: string; right: string }[];
  strict: boolean;
  match?: { matched: number; missing: number; upstream: number };
};
export type Lineage = {
  version: number;
  time: string;
  digest: string;
  rows: number;
  groups: number;
  sources: Origin[];
  fields: TraceField[];
};
export function bindings(term: Term) {
  return [
    { field: term.field, title: "主字段", text: term.field },
    ...conditions(term).map((c, i) => ({
      field: c.field,
      title: "条件 " + (i + 1),
      text: fixedText(c),
    })),
  ];
}
export function upstream(fields: TraceField[], label: string) {
  const seen = new Set<string>(),
    nodes: TraceField[] = [];
  function visit(name: string) {
    const current = fields.find((f) => f.label === name);
    if (!current || seen.has(name)) return;
    seen.add(name);
    nodes.push(current);
    current.dependencies.forEach(visit);
  }
  visit(label);
  return nodes;
}
export function route(sources: Origin[], id?: string) {
  const path: Origin[] = [];
  let next = sources.find((s) => s.id === id);
  while (next && !path.includes(next)) {
    path.unshift(next);
    const parent = next.parent;
    next = sources.find((s) => s.id === parent);
  }
  return path;
}
export function affected(
  terms: Term[],
  fields: TraceField[],
  field: TraceField,
) {
  return terms.flatMap((term, index) => {
    const uses = bindings(term).filter((b) =>
      upstream(fields, b.field).some(
        (f) =>
          f.label === field.label ||
          Boolean(
            field.source &&
              f.source === field.source &&
              f.column === field.column,
          ),
      ),
    );
    return uses.length
      ? [
          {
            index,
            name: term.name,
            via: uses.map((b) => b.title + " · " + b.field).join("、"),
          },
        ]
      : [];
  });
}
