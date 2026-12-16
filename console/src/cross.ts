import type { Cross } from "./vocabulary";
import type { Group } from "./dialogue";

export const palette = [
  "#3057c7",
  "#00867d",
  "#bc641d",
  "#8855bd",
  "#b8356d",
  "#337a9b",
];
// 以原值对齐，空维度和文字“空值”不是同一组。不存在的组合保留空位。
export function project(columns: Cross["columns"], rows: Group[]) {
  return columns.map((column, i) => {
    const index = new Map(column.cells.map((c) => [c.label, c]));
    const cells = rows.map((r) => index.get(r.label));
    return {
      column,
      cells,
      name: column.label ?? "（空值）",
      color: palette[i % palette.length],
      groups: cells.map(
        (cell, k) => cell ?? { label: rows[k].label, rows: 0, value: null },
      ),
    };
  });
}
export function explainCell(
  row: string | null,
  column: string | null,
  cell: Group | undefined,
  unit: string,
) {
  return [
    row ?? "（空值）",
    column ?? "（空值）",
    cell
      ? (cell.value === null ? "无有效值" : cell.value + unit) +
        " · " +
        cell.rows +
        " 行"
      : "无记录",
  ].join(" / ");
}
