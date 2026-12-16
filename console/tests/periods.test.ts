import { expect, it } from "vitest";
import { arithmetic, type Proof } from "../src/datasetBasis";
import {
  atTime,
  momentText,
  formula,
  type Moment,
  type Rule,
} from "../src/indicators";
import type { Answer } from "../src/vocabulary";
const periods = {
  used: 2,
  observed: 3,
  sum: "9007199254740993.01",
  samples: [],
};
const point: Moment = {
  op: "avgAt",
  time: null,
  name: "日均",
  field: "盘点日",
  eligible: 6,
  undated: 1,
  selected: 5,
  valid: 4,
  periods,
};
it("按非空期数解释均值，不用记录数或有日期的期数", () => {
  const p = {
    operation: "avgAt",
    total: "4503599627370496.51",
    valid: 4,
    rows: 5,
  } as Proof;
  const c = {
    report: { total: { moments: [point], note: "按 2 期平均" } },
  } as Answer["calculation"];
  expect(arithmetic(p, c)).toBe(
    "9007199254740993.01 ÷ 2 期 → 4503599627370496.51",
  );
  expect(momentText(point)).toBe("按 2 期平均");
  expect(
    momentText({ ...point, periods: { ...periods, used: 0, sum: null } }),
  ).toBe("无有效期次");
});
it("基础规则展示时间字段，首末时点仍显示日期", () => {
  expect(atTime("avgAt")).toBe(true);
  expect(atTime("avg")).toBe(false);
  expect(
    formula({ op: "avgAt", timeField: "盘点日", left: "件数" } as Rule),
  ).toBe("件数 · 逐期合计平均（按盘点日）");
  expect(
    momentText({
      ...point,
      op: "lastAt",
      periods: undefined,
      time: "2026-12-01",
    }),
  ).toBe("2026-12-01");
});
