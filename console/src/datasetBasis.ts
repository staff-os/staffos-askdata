import {
  fixedConditions,
  valueText,
  valuesOf,
  type Filter,
  type Turn,
} from "./dialogue";
import type { Answer } from "./vocabulary";
import { ops, type Op } from "./indicators";

export const feedbackReasons = [
  "符合预期",
  "口径有误",
  "筛选有误",
  "结果有误",
] as const;
export type Receipt = { id: string; time: string; reason: string };
export type Proof = {
  step: string;
  time: string;
  published: string;
  total: string | null;
  rows: number;
  valid: number | null;
  sum: string | null;
  operation: Op;
  prior: Turn["intent"] | null;
  receipt: Receipt | null;
};
function compare(
  current: Filter[],
  previous: Filter[] | undefined,
  locked: boolean,
) {
  const fields = new Set([...current, ...(previous ?? [])].map((c) => c.field));
  return Array.from(fields, (field) => {
    const before = previous?.find((c) => c.field === field);
    const after = current.find((c) => c.field === field);
    const old = before && valueText(before);
    const value = after && valueText(after);
    const same =
      before?.through === after?.through &&
      !!before?.exclude === !!after?.exclude &&
      JSON.stringify(valuesOf(before).sort()) ===
        JSON.stringify(valuesOf(after).sort());
    const status = !previous
      ? "本步"
      : value === undefined
        ? "已移除"
        : old === undefined
          ? "新增"
          : same
            ? "沿用"
            : "替换";
    return {
      field,
      locked,
      status,
      value: status === "替换" ? old + " → " + value : (value ?? old),
    };
  });
}
export function filterTrace(current: Turn["intent"], prior: Proof["prior"]) {
  return [
    ...compare(
      fixedConditions(current.query),
      prior ? fixedConditions(prior.query) : undefined,
      true,
    ),
    ...compare(current.filters, prior?.filters, false),
  ];
}
export function arithmetic(p: Proof, calculation?: Answer["calculation"]) {
  const row = calculation?.report.total;
  const periods = row?.moments?.[0]?.periods;
  if (p.operation === "avgAt" && periods?.used)
    return periods.sum + " ÷ " + periods.used + " 期 → " + p.total;
  if (row?.note) return row.note;
  if (p.operation === "count") return "包含数值为空的行，共 " + p.rows + " 行";
  if (!p.rows) return "没有符合条件的记录";
  if (p.valid === 0) return "命中行的数值均为空";
  if (p.total === null) return "无有效数值";
  if (p.operation === "avg") return p.sum + " ÷ " + p.valid + " → " + p.total;
  if (row && row.left !== null && row.right !== null) {
    const sign = (
      { add: "+", subtract: "−", divide: "÷", percent: "÷" } as Record<
        string,
        string
      >
    )[p.operation];
    return (
      row.left +
      " " +
      sign +
      " " +
      row.right +
      (p.operation === "percent" ? " × 100" : "") +
      " → " +
      p.total
    );
  }
  return p.valid + " 个有效数值 · " + ops[p.operation] + " " + p.total;
}
