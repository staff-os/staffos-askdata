import { it, expect } from "vitest";
import {
  rangeOf,
  rangeText,
  rangeSize,
  setRange,
  alignRange,
  type FilterGroup,
} from "../src/metricFilter";
import { fresh, formula } from "../src/indicators";
const sh = { field: "仓库", value: "上海仓" };
const either: FilterGroup = {
  mode: "or",
  values: [{ field: "仓库", value: "杭州仓" }],
  groups: [
    { mode: "and", values: [sh, { field: "档位", value: "重点" }], groups: [] },
  ],
};
it("复核公式用括号保留条件层次", () => {
  const rule = fresh([]);
  rule.op = "filter";
  setRange(rule, either);
  expect(rule.condition).toBeNull();
  expect(rangeSize(either)).toBe(3);
  expect(formula(rule)).toContain(
    "仓库 = 杭州仓 或 （仓库 = 上海仓 且 档位 = 重点）",
  );
});
it("切换基础指标时失效维度不能带入旧值", () => {
  const group = alignRange(either, ["仓库"]);
  expect(rangeText(group)).toContain("仓库 = 待填条件");
  expect(rangeText(either)).toContain("档位 = 重点");
});
it("还原为单条件后只保留旧版字段", () => {
  const rule = fresh([]);
  setRange(rule, either);
  setRange(rule, { mode: "and", values: [sh], groups: [] });
  expect(rule.predicate).toBeUndefined();
  expect(rule.condition).toEqual(sh);
  expect(rangeText(rangeOf(rule)!)).toBe("仓库 = 上海仓");
});
