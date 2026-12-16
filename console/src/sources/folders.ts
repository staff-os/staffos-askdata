import type { Source } from "./model";
export type Folder = { id: string; parent: string; name: string };
export type Folders = {
  version: number;
  items: Folder[];
  assigned: Record<string, string>;
};
export const empty: Folders = { version: 0, items: [], assigned: {} };
export const all = "*";
export function directory(tree: Folders, sources: Source[]) {
  const paths = new Map<string, string[]>();
  const names = new Map(tree.items.map((f) => [f.id, f.name]));
  const counts = new Map<string, number>();
  const ordered: Folder[] = [];
  function visit(path: string[], parent: string) {
    for (const item of tree.items
      .filter((f) => f.parent === parent)
      .sort((a, b) =>
        a.name.localeCompare(b.name, "zh-CN", { numeric: true }),
      )) {
      const ids = [...path, item.id];
      paths.set(item.id, ids);
      ordered.push(item);
      visit(ids, item.id);
    }
  }
  visit([], "");
  for (const source of sources) {
    const id = tree.assigned[source.id];
    for (const key of paths.get(id) ?? [""])
      counts.set(key, (counts.get(key) ?? 0) + 1);
  }
  function title(id: string) {
    if (id === all) return "全部连接";
    return (
      paths
        .get(id)
        ?.map((k) => names.get(k))
        .join(" / ") ?? "未归类"
    );
  }
  function contains(scope: string, id: string) {
    return (
      scope === all ||
      (scope === "" ? !paths.has(id) : !!paths.get(id)?.includes(scope))
    );
  }
  const options = [
    { id: all, name: "全部连接", parent: "" },
    { id: "", name: "未归类", parent: "" },
    ...ordered,
  ].map((f) => ({
    ...f,
    count: f.id === all ? sources.length : (counts.get(f.id) ?? 0),
    level: paths.get(f.id)?.length ?? 0,
    path: title(f.id),
  }));
  return { options, title, contains, paths };
}
export function selectPage(
  current: string[],
  page: string[],
  checked: boolean,
) {
  if (!checked) return current.filter((k) => !page.includes(k));
  return [...new Set([...current, ...page])].slice(0, 100);
}
