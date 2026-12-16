import { expect, it } from "vitest";
import {
  initialView,
  shapeLabel,
  shapeChanges,
  heading,
} from "../src/dialogue";
import { explainCell, project } from "../src/cross";
import type { Answer } from "../src/vocabulary";
const row = (label: string | null, value: string | null) => ({
  label,
  value,
  rows: 1,
});
const rows = [row(null, "0"), row("空值", "5"), row("乙", null)];
const columns = [
  { ...row("普通", "5"), cells: [rows[1], rows[0]] },
  { ...row("重点", null), cells: [rows[2]] },
];
const answer: Answer = {
  measure: "库存",
  op: "sum",
  group: "仓库",
  total: "5",
  version: 1,
  rows: 3,
  groups: rows,
  hits: [],
  cross: { field: "档位", columns },
};
it("分组顺序和分页只影响展示，真实的空分组与空值文字各自对齐", () => {
  const split = project(columns, [rows[1], rows[2], rows[0]]);
  expect(split[0].groups.map((r) => r.value)).toEqual(["5", null, "0"]);
  expect(split[0].cells[1]).toBeUndefined();
  expect(split[1].cells[1]?.rows).toBe(1);
  expect(project(columns, [rows[0]])[0].column.value).toBe("5");
});
it("缺失、空值和零的说明不同", () => {
  expect(explainCell(null, "重点", undefined, "")).toContain("无记录");
  expect(explainCell("乙", "重点", rows[2], "")).toContain("无有效值");
  expect(explainCell(null, "普通", rows[0], "件")).toContain("0件");
});
it("交叉表默认视图，口径比较包含列维度，历史清楚列示双维", () => {
  expect(initialView(answer)).toBe("table");
  expect(shapeLabel(answer)).toContain("仓库 × 档位");
  expect(shapeChanges(answer, { ...answer, cross: undefined })).toEqual([
    "列维度",
  ]);
  expect(
    shapeChanges(answer, { ...answer, cross: undefined, column: "档位" }),
  ).toEqual([]);
  expect(
    heading({
      measure: "库存",
      op: "",
      group: "仓库",
      column: "档位",
      condition: null,
    }),
  ).toContain("仓库 × 档位");
});
