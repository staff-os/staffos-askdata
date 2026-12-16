import { fresh, type Term } from "./vocabulary";
import type { ModelField } from "./datasets";
export type Line = {
  number: number;
  name: string;
  term?: Term | null;
  previous?: Term | null;
  included: boolean;
  same: boolean;
  issue: string;
};
export type Report = { lines: Line[]; problem: string; terms: Term[] };
export const headers = [
  "术语",
  "业务域",
  "业务对象",
  "绑定字段",
  "业务释义",
  "同义词",
  ...[1, 2, 3, 4].flatMap((i) => ["条件字段" + i, "条件值" + i, "附加值" + i]),
  "负责人",
  "示例问法",
  "反例",
];
export function template() {
  const url = URL.createObjectURL(
    new Blob(["\ufeff" + headers.join(",") + "\r\n"], {
      type: "text/csv;charset=utf-8",
    }),
  );
  const link = document.createElement("a");
  link.download = "业务词典模板.csv";
  link.href = url;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
export function baseTerms(rows: Term[], fields: ModelField[]) {
  return rows.length === 1 &&
    JSON.stringify(rows[0]) === JSON.stringify(fresh(fields))
    ? []
    : rows;
}
export function status(line: Line) {
  if (line.issue) return "需修正";
  if (line.same) return "一致";
  return line.previous ? "更新" : "新增";
}
export function edited(lines: Line[], selected: number[]) {
  const ids = new Set(selected);
  return lines.some((line) => line.included !== ids.has(line.number));
}
