import { it, expect } from "vitest";
import {
  fresh,
  ready,
  compareFields,
  type Review,
} from "../src/datasetRestore";
const field = {
  role: "number",
  op: "sum",
  definition: "主表 · amount",
  label: "存量",
  control: "total",
  sum: "9007199254740993.01",
} as const;
const review: Review = {
  current: {
    version: 2,
    rows: 2,
    groups: 1,
    fields: [{ ...field, sum: "9007199254740993.02" }],
  },
  history: {
    version: 1,
    rows: 1,
    groups: 1,
    fields: [field, { ...field, label: "金额", control: "calculatedTotal" }],
  },
  missingSchema: false,
  readers: 0,
  rules: 0,
  digest: "sample",
};
it("精确对照大数和字段变化", () => {
  expect(compareFields(review).map((item) => item.change)).toEqual([
    "合计变化",
    "恢复字段",
  ]);
});
it("复核须填写行数及计算度量，确认影响，遵守质量规则", () => {
  const draft = {
    rows: "1",
    total: "-12.25",
    calculatedTotal: "0",
    reason: "复核当月库存",
    confirm: true,
  };
  expect(ready(review, draft)).toBe(true);
  expect(ready(review, fresh())).toBe(false);
  for (const diff of [
    { rows: "2" },
    { total: "1e5" },
    { calculatedTotal: "" },
    { confirm: false },
    { reason: "   " },
  ])
    expect(ready(review, { ...draft, ...diff })).toBe(false);
  expect(
    ready({ ...review, quality: { rows: 1, passed: false, items: [] } }, draft),
  ).toBe(false);
});
