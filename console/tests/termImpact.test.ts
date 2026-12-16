import { it, expect } from "vitest";
import {
  delta,
  display,
  verdict,
  filterChanges,
  position,
} from "../src/termImpact";
import type { Answer, Impact, ImpactChange } from "../src/vocabulary";

const answer: Answer = {
  measure: "货值",
  op: "sum",
  group: "仓库",
  total: "49",
  rows: 2,
  version: 1,
  groups: [],
  hits: [],
};
const changes: ImpactChange[] = [
  {
    axis: { kind: "row", row: "杭州仓", column: null },
    before: { value: "19", rows: 1 },
    after: null,
    delta: null,
  },
  {
    axis: { kind: "cell", row: "成都仓", column: "普通" },
    before: null,
    after: { value: "19", rows: 1 },
    delta: null,
  },
];
const report: Impact = {
  version: 1,
  before: { ...answer, column: null },
  delta: "0",
  sameMeasure: true,
  sameAxes: true,
  error: null,
  changes,
};

it("同题对比优先呈现隐藏的分组变化和行数变化", () => {
  expect(verdict(report, answer)).toContain("分组有变化");
  expect(verdict({ ...report, changes: [] }, { ...answer, rows: 3 })).toContain(
    "行数有变化",
  );
  expect(verdict({ ...report, sameMeasure: false }, answer)).toContain(
    "不计算差额",
  );
  expect(verdict({ ...report, sameAxes: false }, answer)).toContain(
    "分组维度已改变",
  );
  expect(verdict({ ...report, before: null }, answer)).toContain("无法回答");
});
it("变化筛选按维度范围和分组名取交集", () => {
  expect(filterChanges(changes, "", " 仓 ")).toEqual(changes);
  expect(filterChanges(changes, "cell", "普通")).toEqual([changes[1]]);
  expect(filterChanges(changes, "row", "普通")).toEqual([]);
  expect(
    position({ ...changes[0], axis: { kind: "row", row: null, column: null } }),
  ).toBe("（空值）");
});
it("不把空组或无有效数值补零，不用浮点数转换差额", () => {
  expect(display(null)).toBe("未命中");
  expect(display({ value: null, rows: 2 })).toBe("无有效数值");
  expect(display({ value: "0", rows: 1 })).toBe("0");
  expect(delta("9007199254740993.01")).toBe("+9007199254740993.01");
  expect(delta("-0.01")).toBe("-0.01");
});
