import type { Op } from "./datasets";
import type { QualityReport } from "./quality";

export type VersionPage = {
  entries: {
    version: number;
    time: string;
    operation: string;
    rows: number;
    groups: number;
    note?: { target: number; reason: string } | null;
  }[];
  more: boolean;
  boundary: number;
};
type Column = {
  label: string;
  definition: string;
  role: string;
  op: Op;
  sum: string | null;
  control: "total" | "calculatedTotal" | null;
};
type Side = { version: number; rows: number; groups: number; fields: Column[] };
export type Review = {
  current: Side;
  history: Side;
  quality?: QualityReport | null;
  missingSchema: boolean;
  readers: number;
  rules: number;
  digest: string;
};
export const fresh = () => ({
  rows: "",
  total: "",
  calculatedTotal: "",
  reason: "",
  confirm: false,
});
export function ready(review: Review, draft: ReturnType<typeof fresh>) {
  const reason = draft.reason.trim();
  return (
    draft.confirm &&
    reason.length >= 4 &&
    reason.length <= 160 &&
    !/[\r\n]/.test(reason) &&
    review.quality?.passed !== false &&
    /^\d+$/.test(draft.rows.trim()) &&
    Number(draft.rows) === review.history.rows &&
    review.history.fields.every(
      (f) =>
        !f.control ||
        /^[+-]?\d{1,26}(\.\d{1,8})?$/.test(draft[f.control].trim()),
    )
  );
}
// 按业务名对齐，重命名保留新旧两行，金额保持服务端原始精度。
export function compareFields(review: Review) {
  const now = review.current.fields,
    then = review.history.fields;
  return Array.from(new Set([...then, ...now].map((f) => f.label)), (label) => {
    const a = now.find((f) => f.label === label),
      b = then.find((f) => f.label === label);
    return {
      label,
      sides: [a, b],
      change: !a
        ? "恢复字段"
        : !b
          ? "移除字段"
          : a.definition !== b.definition || a.role !== b.role || a.op !== b.op
            ? "定义变化"
            : a.sum !== b.sum
              ? "合计变化"
              : "",
    };
  });
}
