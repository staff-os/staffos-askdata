import {
  blankSide,
  initializeSide,
  eligible,
  validSide,
  type Field,
  type InputSide,
  type Relation,
  type Spec,
} from "./datasets";
import type { Source } from "./sources/model";
export type Pair = { left: string; right: string };
export type Link = {
  parent: string;
  table: Relation;
  pairs: Pair[];
  strict: boolean;
};
export type Node = {
  side: InputSide;
  parent: number;
  pairs: Pair[];
  strict: boolean;
  changed: boolean;
  original?: string;
};
export const emptyPair = (): Pair => ({ left: "", right: "" });
export const blankNode = (): Node => ({
  side: blankSide(),
  parent: 0,
  pairs: [emptyPair()],
  strict: true,
  changed: false,
});

export function linksFor(spec: Spec): Link[] {
  return (
    spec.links ??
    (spec.lookup
      ? [
          {
            table: spec.lookup,
            parent: spec.main.source,
            pairs: [{ left: spec.main.key, right: spec.lookup.key }],
            strict: spec.strict,
          },
        ]
      : [])
  );
}
export function openGraph(sources: Source[], spec?: Spec, launch?: string) {
  const restored: Node[] = [];
  function add(ref?: Relation, link?: Link) {
    const s = sources.find((v) => v.id === (ref?.source || launch));
    const node = blankNode();
    node.original = ref?.source;
    node.changed = !!ref && s?.revision !== ref.revision;
    if (s) node.side = initializeSide(s, node.changed ? undefined : ref);
    if (link) {
      node.parent = ids.indexOf(link.parent);
      node.strict = link.strict;
      if (!node.changed && !restored[node.parent].changed)
        node.pairs = link.pairs.map((p) => ({ ...p }));
    }
    restored.push(node);
  }
  const links = spec ? linksFor(spec) : [];
  const ids = [spec?.main.source, ...links.map((l) => l.table.source)];
  add(spec?.main);
  for (const link of links) add(link.table, link);
  const fields: Field[] = [];
  for (const f of spec?.fields || []) {
    const id = f.source || (f.right ? spec?.lookup?.source : spec?.main.source);
    if (id && restored.some((v) => v.side.ref.source === id && !v.changed))
      fields.push({ ...f, source: id, right: id !== spec?.main.source });
  }
  return { nodes: restored, fields };
}
export function graphLinks(nodes: Node[]): Link[] {
  return nodes.slice(1).map((n) => ({
    parent: nodes[n.parent].side.ref.source,
    table: n.side.ref,
    pairs: n.pairs,
    strict: n.strict,
  }));
}
export function removeSet(nodes: Node[], index: number) {
  const drop = new Set([index]);
  nodes.forEach((n, i) => {
    if (i && drop.has(n.parent)) drop.add(i);
  });
  return drop;
}
export function without(nodes: Node[], drop: Set<number>) {
  const keep = nodes.filter((_, i) => !drop.has(i));
  return keep.map((n) => ({ ...n, parent: keep.indexOf(nodes[n.parent]) }));
}
export function status(nodes: Node[], i: number) {
  const n = nodes[i];
  if (!n.side.ref.source) return "请选择连接";
  if (!n.side.columns.length) return "等待探查字段";
  if (!validSide(n.side, false)) return "请确认租户范围";
  if (!i) return "";
  const up = nodes[n.parent].side;
  if (
    n.pairs.some(
      (p) =>
        !eligible(up).some((c) => c.name === p.left) ||
        !eligible(n.side).some((c) => c.name === p.right),
    )
  )
    return "请选择关联键";
  if (
    ["left", "right"].some(
      (k) =>
        new Set(n.pairs.map((p) => p[k as keyof Pair])).size !== n.pairs.length,
    )
  )
    return "关联键不能重复";
  return "";
}
export function orderTree(nodes: Node[]) {
  const result: { index: number; depth: number }[] = [];
  function visit(index: number, depth: number) {
    result.push({ index, depth });
    nodes.forEach((n, i) => {
      if (i && n.parent === index) visit(i, depth + 1);
    });
  }
  visit(0, 0);
  return result;
}
