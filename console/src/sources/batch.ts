export type Picked = { object: string; name: string };
export const limit = 12;
export function namesInUse(items: Picked[], existing: string[]) {
  const taken = new Set(existing.map((v) => v.trim().toLowerCase()));
  const names = items.map((v) => v.name.trim().toLowerCase());
  return names.map((v, i) =>
    !v
      ? "填写连接名称"
      : v.length > 64
        ? "最多 64 个字符"
        : taken.has(v)
          ? "已有同名连接"
          : names.some((n, j) => i !== j && v === n)
            ? "本批名称重复"
            : "",
  );
}
export function matchObjects(
  tables: string[],
  schema: string,
  text: string,
  used: Map<string, string>,
  onlyNew: boolean,
) {
  const term = text.trim().toLowerCase();
  return tables.filter(
    (t) =>
      (!onlyNew || !used.has(t)) &&
      (!term ||
        [t, schema + "." + t].some((s) => s.toLowerCase().includes(term))),
  );
}
