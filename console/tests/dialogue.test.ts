import { expect, it } from "vitest";
import {
  shapeChanges,
  shapeLabel,
  unsupportedFilters,
  changeFilter,
  recentPeriod,
  setValues,
  filterText,
  valuesOf,
  ordered,
  insight,
  initialView,
  type Group,
} from "../src/dialogue";
import type { Answer } from "../src/vocabulary";
it("日期区间按可见末日倒推并保存两端，转为单选可以选中起点", () => {
  expect(recentPeriod("2024-03-01", 7)).toBe("2024-02-24");
  expect(recentPeriod("2026-02", 3)).toBe("2025-12");
  const f = { field: "入库日", value: "2026-01", through: "2026-03" };
  expect(filterText(f)).toBe("入库日 2026-01 至 2026-03");
  expect(changeFilter([f], f.field, f.value)).toEqual([
    { field: f.field, value: f.value },
  ]);
});
it("筛选保留精确值、方向与其他维度，移除最后一个值后解除条件", () => {
  const tier = [{ field: "档位", value: "普通" }];
  const combined = setValues(tier, "仓库", ["甲,南=1", "乙、北"], true);
  expect(valuesOf(combined[1])).toEqual(["甲,南=1", "乙、北"]);
  expect(filterText(combined[1])).toBe("仓库 排除「甲,南=1」、「乙、北」");
  const included = setValues(combined, "仓库", ["甲"], false);
  expect(filterText(included[1])).toBe("仓库 = 甲");
  expect(setValues(included, "仓库", [], false)).toEqual(tier);
});
it("口径调整区分汇总、指标和记录数，冲突筛选必须显式处理", () => {
  const before = { measure: "库存金额", group: "仓库", op: "sum" } as const;
  expect(shapeLabel(before)).toBe("库存金额 · 合计 · 按仓库分组");
  expect(shapeChanges(before, { ...before, op: "avg", group: "" })).toEqual([
    "汇总",
    "分组",
  ]);
  expect(shapeChanges(before, before)).toEqual([]);
  expect(shapeLabel({ measure: "记录数", op: "count", group: "" })).toContain(
    "计数 · 不分组",
  );
  expect(shapeLabel({ ...before, op: "metric" })).toContain("已发布指标");
  const filters = [
    { field: "仓库", value: "上海" },
    { field: "货值档", value: "普通" },
  ];
  expect(unsupportedFilters(filters, ["仓库"])).toEqual(["货值档"]);
  expect(unsupportedFilters(filters)).toEqual([]);
});
it("替换与移除只改选中维度，保留带标点的值及原始条件", () => {
  const origin = [
    { field: "仓库", value: "上海" },
    { field: "货值档", value: "普通" },
  ];
  const selected = changeFilter(origin, "仓库", "杭州,南=1");
  expect(selected).toEqual([{ field: "仓库", value: "杭州,南=1" }, origin[1]]);
  expect(changeFilter(selected, "仓库", "杭州,南=1")).toEqual([origin[1]]);
  expect(changeFilter(selected, "货值档")).toEqual([selected[0]]);
  expect(changeFilter([], "仓库", "上海")).toEqual([origin[0]]);
  expect(origin[0].value).toBe("上海");
});
const groups: Group[] = [
  "-2",
  "-12.5",
  null,
  "0",
  "9007199254740993.05",
  "9007199254740993.04",
  "-2.0",
].map((value, i) => ({ label: String(i), rows: 1, value }));
it("大数、小数和负数精确排序，空值最后，原顺序不变", () => {
  expect(ordered(groups, "desc").map((g) => g.label)).toEqual([
    "4",
    "5",
    "3",
    "0",
    "6",
    "1",
    "2",
  ]);
  expect(ordered(groups, "asc").map((g) => g.label)).toEqual([
    "1",
    "0",
    "6",
    "3",
    "5",
    "4",
    "2",
  ]);
  expect(ordered(groups, "original")).toBe(groups);
  expect(insight(groups, "件")).toContain("4（9007199254740993.05件）");
  expect(insight([groups[0], groups[6], groups[1]], "")).toContain("2 组并列");
  expect(insight([groups[2]], "")).toContain("没有有效数值");
});
it("日期用折线，类别用柱形，单组直接看表", () => {
  const data: Answer = {
    group: "入库日期",
    groups,
    measure: "库存",
    op: "sum",
    total: null,
    version: 1,
    hits: [],
    rows: 7,
  };
  expect(initialView(data)).toBe("line");
  expect(initialView({ ...data, group: "门店" })).toBe("bar");
  expect(initialView({ ...data, groups: groups.slice(0, 1) })).toBe("table");
});
