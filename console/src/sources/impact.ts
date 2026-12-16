import type { Head } from "../datasets";
import { linksFor } from "../relations";
import type { Column, Directory, Source } from "./model";

export function usageNotice(dir: Directory, id: string) {
  const usage = dir.usage?.[id];
  if (!usage) return "";
  return (
    (usage.restricted
      ? "此连接有你无法维护的数据集引用。"
      : "此连接已用于已发布的数据集。") +
    "修改或暂停后，已有快照保持可用，更新数据集前需重新核对连接。"
  );
}
export function impactFor(
  head: Head,
  source: Source,
  dir: Directory,
  current?: Column[],
) {
  if (!head.active) return;
  const spec = head.spec;
  const links = linksFor(spec);
  const main = source.id === spec.main.source;
  const ref = main
    ? spec.main
    : links.find((l) => l.table.source === source.id)?.table;
  if (!ref) return;
  const names = new Map(dir.sources.map((s) => [s.id, s.name]));
  const fields = new Map<string, { role: string; target: string }[]>();
  function use(name: string, role: string, target: string) {
    if (!fields.has(name)) fields.set(name, []);
    fields.get(name)!.push({ role, target });
  }
  if (ref.tenant) use(ref.tenant, "租户列", "限定当前租户");
  for (const link of links) {
    for (const { left, right } of link.pairs) {
      if (link.parent === source.id)
        use(
          left,
          "关联键",
          (names.get(link.table.source) || "关联表") + " · " + right,
        );
      if (link.table.source === source.id)
        use(
          right,
          "关联键",
          (names.get(link.parent) || "上游表") + " · " + left,
        );
    }
  }
  for (const f of spec.fields) {
    if (
      (f.source || (f.right ? spec.lookup?.source : spec.main.source)) !==
      source.id
    )
      continue;
    use(
      f.column,
      f.role === "input" ? "计算输入" : f.role === "number" ? "度量" : "维度",
      f.label,
    );
  }
  const schema = dir.schemas?.[head.id];
  const baseline =
    schema?.version === head.version ? schema.types[source.id] : undefined;
  // 租户范围检查可能自动采用多列，发布时实际参与的隐藏隔离列也需核对。
  for (const col of Object.keys(baseline ?? {})) {
    if (!fields.has(col)) use(col, "租户列", "自动核对租户");
  }
  const rows = Array.from(fields, ([column, uses]) => {
    const matches = current?.filter((c) => c.name === column);
    const before =
      baseline && Object.prototype.hasOwnProperty.call(baseline, column)
        ? baseline[column]
        : undefined;
    const actual =
      matches?.length === 1
        ? (matches[0].physical ?? matches[0].type)
        : undefined;
    const issue = !matches
      ? ""
      : !matches.length
        ? "缺少此列"
        : matches.length > 1
          ? "列名重复"
          : before && actual !== before
            ? "类型变化"
            : "";
    return { column, uses, issue, before, actual };
  });
  const drift = rows.filter((r) => r.issue === "类型变化").length;
  const unknown = rows.some((r) => !r.before);
  const issues = rows.filter((r) => r.issue).length;
  const changed = ref.revision !== source.revision;
  const paused = [spec.main, ...links.map((l) => l.table)].some(
    (t) => !dir.sources.some((s) => s.id === t.source && !s.paused),
  );
  const status = source.paused
    ? "已暂停"
    : issues
      ? drift === issues
        ? drift + " 列类型变化"
        : issues + " 列异常"
      : paused
        ? "其他连接不可用"
        : changed
          ? "连接已换版"
          : current
            ? "源列齐全"
            : "未核对";
  return {
    head,
    rows,
    issues,
    drift,
    unknown,
    changed,
    paused,
    status,
    revision: ref.revision,
    role: main ? "主表" : "关联表",
    search: [
      spec.name,
      ...rows.flatMap((row) => [row.column, ...row.uses.map((u) => u.target)]),
    ]
      .join(" ")
      .toLowerCase(),
  };
}
