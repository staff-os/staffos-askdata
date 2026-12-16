import type { Field, Head } from "./datasets";
import { targetFor } from "./revisions";
import type { Node } from "./relations";
import type { Directory } from "./sources/model";

export type Missing = {
  source: string;
  label: string;
  column: string;
  before?: string;
  target?: string;
  after?: string;
};
export type Repair = {
  original: Field;
  previous?: string;
  previousSource?: string;
  options: { name: string; type: string }[];
  chosen?: Field;
  backup?: Field;
  removed: boolean;
};

export function planRepairs(
  head: Head | undefined,
  nodes: Node[],
  fields: Field[],
  dir: Directory | undefined,
): Repair[] {
  if (!head) return [];
  const baseline = dir?.schemas?.[head.id];
  const result: Repair[] = [];
  for (const old of head.spec.fields) {
    const source =
      old.source ||
      (old.right ? head.spec.lookup?.source : head.spec.main.source);
    if (!source) continue;
    const node = targetFor(head.spec, nodes, source);
    if (!node) continue;
    const target = node.side.ref.source;
    const moved = target !== source;
    if (!moved && node.side.columns.some((c) => c.name === old.column))
      continue;
    if (
      moved &&
      fields.some(
        (f) =>
          f.source === target &&
          f.role &&
          f.column === old.column &&
          f.label === old.label,
      )
    )
      continue;
    const types =
      baseline?.version === head.version ? baseline.types[source] : undefined;
    const previous =
      types && Object.prototype.hasOwnProperty.call(types, old.column)
        ? types[old.column]
        : undefined;
    const columns = new Map<string, string>();
    for (const c of node.side.columns)
      columns.set(c.name, columns.has(c.name) ? "" : c.physical || c.type);
    const options = fields
      .filter((f) => f.source === target && columns.get(f.column))
      .map((f) => ({ name: f.column, type: columns.get(f.column)! }));
    // 从字段页退回来源页再前进时，仍保留编辑过的同名业务字段。
    const chosen = fields.find(
      (f) => f.source === target && f.role && f.label === old.label,
    );
    result.push({
      original: { ...old, source: target },
      previousSource: moved ? source : undefined,
      previous,
      options,
      chosen,
      removed: false,
    });
  }
  return result;
}

export function freeTarget(r: Repair, fields: Field[], name: string) {
  const target = fields.find(
    (f) => f.source === r.original.source && f.column === name,
  );
  return target &&
    (!target.role || target === r.chosen) &&
    (!target.right || r.original.role !== "number")
    ? target
    : undefined;
}

export function assignColumn(r: Repair, fields: Field[], name: string | null) {
  const next = name ? freeTarget(r, fields, name) : undefined;
  if (name && (!next || !r.options.some((o) => o.name === name))) return;
  if (r.chosen) {
    if (r.backup) Object.assign(r.chosen, r.backup);
    else r.chosen.role = "";
  }
  r.removed = name === null;
  r.chosen = next;
  r.backup = next ? { ...next } : undefined;
  if (next) {
    const { role, label, op } = r.original;
    Object.assign(next, { role, label, op });
  }
}
