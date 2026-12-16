import type { ModelField } from "./datasets";
export type Quality = {
  unique: string[];
  required: string[];
  window?: { field: string; from: string; through: string } | null;
};
export type QualityReport = {
  rows: number;
  passed: boolean;
  items: {
    kind: "unique" | "required" | "window";
    fields: string[];
    missing: number;
    duplicates: number;
    outside: number;
  }[];
};
export function qualityDraft(q?: Quality | null): Quality {
  return {
    unique: [...(q?.unique || [])],
    required: [...(q?.required || [])],
    window: q?.window ? { ...q.window } : undefined,
  };
}
export function ruleCount(q?: Quality | null) {
  return q
    ? Number(!!q.unique.length) + q.required.length + Number(!!q.window)
    : 0;
}
export function ruleText(q?: Quality | null) {
  if (!q || !ruleCount(q)) return "未设置";
  return [
    q.unique.length ? "唯一键 " + q.unique.join(" + ") : "",
    q.required.length ? "必填 " + q.required.join("、") : "",
    q.window
      ? q.window.field + " " + q.window.from + " 至 " + q.window.through
      : "",
  ]
    .filter(Boolean)
    .join(" · ");
}
export function temporalFields(fields: ModelField[]) {
  return fields.filter((f) => f.role === "day" || f.role === "month");
}
export function qualityError(q: Quality, fields: ModelField[]) {
  if (q.unique.length > 4) return "唯一键最多选择四个维度";
  if (
    q.unique.some(
      (k) => !fields.some((f) => f.label === k && f.role !== "number"),
    )
  )
    return "唯一键维度已变更，请移除失效项或恢复字段";
  if (q.required.some((k) => !fields.some((f) => f.label === k)))
    return "必填字段已变更，请移除失效项或恢复字段";
  const w = q.window;
  if (!w) return "";
  const field = temporalFields(fields).find((f) => f.label === w.field);
  if (!field) return "日期字段已变更，请重新选择或取消日期范围";
  const length = field.role === "month" ? 7 : 10;
  if (![w.from, w.through].every((v) => v.length === length && v >= "1000"))
    return "请按日期字段粒度填写完整起止范围";
  if (w.from > w.through) return "开始时间不能晚于结束时间";
  return "";
}
