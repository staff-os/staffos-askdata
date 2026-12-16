import { sameEndpoint, type Directory, type Source } from "./model";

export function peers(source: Source, dir: Directory) {
  const targets = new Map(dir.connections.map((c) => [c.ref, c.endpoint]));
  const endpoint = targets.get(source.ref);
  if (!endpoint) return [];
  return [
    source,
    ...dir.sources.filter(
      (s) => s.id !== source.id && sameEndpoint(endpoint, targets.get(s.ref)),
    ),
  ];
}

export function findPeers(list: Source[], q: string) {
  const term = q.trim().toLowerCase();
  return list.filter((s) =>
    [s.name, s.object].some((v) => v.toLowerCase().includes(term)),
  );
}

export function selectedItems(list: Source[], selection: string[]) {
  const ids = new Set(selection);
  return list
    .filter((s) => ids.has(s.id) && !s.paused)
    .map(({ id, revision }) => ({ id, revision }));
}
