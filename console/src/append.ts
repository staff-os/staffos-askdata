import type { Head, Spec } from "./datasets";
import { linksFor } from "./relations";
import type { Source } from "./sources/model";
export type Rule = { keys: string[]; mode: "partition" | "unique" };
export type Action = { kind: "remove" | "restore"; version: number };
export type Receipt = {
  action?: Action;
  rule: Rule;
  rows: number;
  partitions: number;
  correction?: { version: number; rows: number; firstTotal: string | null };
};
export type Entry = {
  version: number;
  time: string;
  active: boolean;
  rows: number;
  receipt?: Receipt;
  editable: boolean;
  replacedBy?: number;
  restorable?: boolean;
  removedBy?: number;
  restoredBy?: number;
};
export type Uploads = Record<string, { file: string; name: string }>;
export function axes(spec: Spec) {
  return spec.fields.filter(
    (f) =>
      (f.source ? f.source === spec.main.source : !f.right) &&
      ["text", "day", "month"].includes(f.role),
  );
}
export function inputs(spec: Spec, sources: Source[]) {
  const links = linksFor(spec);
  return [spec.main, ...links.map((l) => l.table)].map((ref, i) => {
    const source = sources.find((s) => s.id === ref.source);
    const columns = new Set<string>();
    if (ref.tenant) columns.add(ref.tenant);
    for (const link of links)
      for (const pair of link.pairs) {
        if (link.parent === ref.source) columns.add(pair.left);
        if (link.table.source === ref.source) columns.add(pair.right);
      }
    for (const f of spec.fields)
      if (
        (f.source || (f.right ? spec.lookup?.source : spec.main.source)) ===
        ref.source
      )
        columns.add(f.column);
    return {
      id: ref.source,
      label: i ? "关联表 " + i : "主表",
      file: source?.ref === "csv",
      name: source?.name,
      available: !!source && !source.paused && source.revision === ref.revision,
      columns: [...columns],
    };
  });
}
export function blocker(h: Head, sources: Source[]) {
  if (!h.active) return "上版已撤回，请重新发布完整数据。";
  if (inputs(h.spec, sources).some((s) => !s.available))
    return "连接已变更或暂停，请先恢复或整份替换。";
  if (!axes(h.spec).length)
    return "上版缺少可用于防重的主表维度，请整份替换并选取日期或编号。";
  return "";
}
export function importName(v: Entry) {
  if (!v.active) return "已撤回";
  if (!v.receipt) return v.version === 1 ? "首次发布" : "整份替换";
  const { correction, rows, action } = v.receipt;
  if (action)
    return (
      (action.kind === "remove" ? "移除" : "恢复") +
      " v" +
      action.version +
      " · " +
      rows +
      " 行"
    );
  return correction
    ? "更正 v" + correction.version + " · " + rows + " 行"
    : "追加 " + rows + " 行";
}
export function appendPayload(
  h: Head,
  append: Rule,
  uploads: Uploads,
  target?: Entry,
) {
  const spec = { ...h.spec, id: h.id, version: h.version };
  const config = { spec, append, replaceVersion: target?.version };
  if (!spec.links)
    return {
      ...config,
      file: uploads[spec.main.source]?.file,
      lookupFile: spec.lookup ? uploads[spec.lookup.source]?.file : undefined,
    };
  return {
    ...config,
    files: Object.fromEntries(
      Object.entries(uploads).map(([id, v]) => [id, v.file]),
    ),
  };
}
