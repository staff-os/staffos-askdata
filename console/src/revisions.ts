import {
  eligible,
  validSide,
  type Field,
  type Head,
  type Spec,
} from "./datasets";
import { linksFor, type Node, type Pair } from "./relations";
import type { Directory } from "./sources/model";

export type Revision = {
  source: string;
  before: number;
  after: number;
  kept: string[];
  adjusted: string[];
  removed: string[];
};

export function refs(spec: Spec) {
  return [spec.main, ...linksFor(spec).map((l) => l.table)];
}
export function binding(
  spec: Spec,
  id: string,
  sourceName: (id: string) => string,
  outgoingOnly = false,
) {
  const table = refs(spec).find((r) => r.source === id);
  const lines = linksFor(spec)
    .filter((l) => l.parent === id || (!outgoingOnly && l.table.source === id))
    .map(
      (l) =>
        sourceName(l.parent) +
        " → " +
        sourceName(l.table.source) +
        " · " +
        l.pairs.map((p) => p.left + " = " + p.right).join(" 且 ") +
        (l.strict ? " · 全部匹配" : " · 保留缺失"),
    );
  return [table?.tenant ? "租户列 " + table.tenant : "专用来源", ...lines];
}

// 原节点的连接发生替换时，根据节点身份追踪。不按数组下标推测替代关系。
export function targetFor(spec: Spec, nodes: Node[], id: string) {
  const same = nodes.find((n) => n.side.ref.source === id);
  if (same) return same;
  return nodes.find(
    (n) =>
      n.original === id &&
      n.side.ref.source &&
      !refs(spec).some((r) => r.source === n.side.ref.source),
  );
}
export function transferKey(spec: Spec | undefined, nodes: Node[]) {
  if (!spec) return "";
  const old = refs(spec).map((r) => r.source);
  const ids = nodes.map((n) => n.side.ref.source).filter(Boolean);
  if (
    (nodes[0]?.side.ref.source &&
      spec.main.source !== nodes[0].side.ref.source) ||
    (ids.some((id) => !old.includes(id)) && old.some((id) => !ids.includes(id)))
  )
    return JSON.stringify(ids);
  return "";
}

export function revisionPlan(
  head: Head | undefined,
  nodes: Node[],
  fields: Field[],
  dir: Directory | undefined,
) {
  if (!head) return;
  const spec = head.spec;
  const sources = refs(spec);
  const byId = (id: string) => targetFor(spec, nodes, id);
  const changed = sources.filter((old) => {
    const n = byId(old.source);
    return (
      n &&
      (n.side.ref.source !== old.source || n.side.ref.revision !== old.revision)
    );
  });
  if (!changed.length) return;
  const schema = dir?.schemas?.[head.id];
  function compatible(n: Node, column: string, original: string) {
    const { side } = n;
    if (!validSide(side, false)) return false;
    const types =
      schema && schema.version === head?.version
        ? schema.types[original]
        : undefined;
    const matches = eligible(side).filter((c) => c.name === column);
    return (
      !!types &&
      Object.prototype.hasOwnProperty.call(types, column) &&
      matches.length === 1 &&
      types[column].toLowerCase() ===
        (matches[0].physical ?? matches[0].type).toLowerCase()
    );
  }
  const candidates: Field[] = [];
  const keys: { node: Node; pairs: Pair[] }[] = [];
  const tables = changed.map((old) => {
    const id = old.source;
    const n = byId(id)!;
    const target = n.side.ref.source;
    const source = dir?.sources.find((s) => s.id === target);
    const proposals: string[] = [],
      manual: string[] = [],
      selected: string[] = [];
    const right = n !== nodes[0];
    const sameSide = right === (spec.main.source !== id);
    for (const f of spec.fields) {
      const origin =
        f.source || (f.right ? spec.lookup?.source : spec.main.source);
      if (origin !== id) continue;
      if (
        fields.some(
          (v) => v.source === target && v.role && v.column === f.column,
        )
      ) {
        selected.push(f.label);
      } else if (
        sameSide &&
        compatible(n, f.column, id) &&
        !fields.some((v) => v.role && v.label === f.label)
      ) {
        candidates.push({ ...f, right, source: target });
        proposals.push(f.label + " ← " + f.column);
      } else manual.push(f.label + " · " + f.column);
    }
    return {
      id,
      target,
      before: old.revision,
      after: n.side.ref.revision,
      object: source?.object || "CSV",
      ready: validSide(n.side, false),
      proposals,
      manual,
      selected,
    };
  });
  const connections = linksFor(spec).flatMap((l) => {
    if (
      !changed.some((c) => c.source === l.parent || c.source === l.table.source)
    )
      return [];
    const parent = byId(l.parent),
      child = byId(l.table.source);
    if (!child || !parent) return [];
    const same = child !== nodes[0] && nodes[child.parent] === parent;
    const filled = child.pairs.some((p) => p.left || p.right);
    const ready =
      same &&
      !filled &&
      l.pairs.every(
        (p) =>
          compatible(parent, p.left, l.parent) &&
          compatible(child, p.right, l.table.source),
      );
    if (ready) keys.push({ node: child, pairs: l.pairs });
    const state = !same
      ? "路径已调整"
      : filled
        ? "保留当前选择"
        : ready
          ? "可带入"
          : "请手动选择整组键";
    return [
      {
        parent: parent.side.ref.source,
        child: child.side.ref.source,
        description: l.pairs.map((p) => p.left + " = " + p.right).join(" 且 "),
        state,
      },
    ];
  });
  return {
    tables,
    connections,
    candidates,
    keys,
    transfer: tables.some((t) => t.id !== t.target),
  };
}

export function applyPlan(
  plan: ReturnType<typeof revisionPlan>,
  fields: Field[],
) {
  if (!plan) return;
  for (const candidate of plan.candidates) {
    const existing = fields.find(
      (f) => f.source === candidate.source && f.column === candidate.column,
    );
    if (!existing) fields.push({ ...candidate });
    else if (!existing.role) Object.assign(existing, candidate);
  }
  for (const { node, pairs } of plan.keys) {
    if (!node.pairs.some((p) => p.left || p.right))
      node.pairs = pairs.map((p) => ({ ...p }));
  }
}
