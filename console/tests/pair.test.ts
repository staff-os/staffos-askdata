import { it, expect } from "vitest";
import {
  explainRows,
  ledger,
  filterLedger,
  type PairResult,
  type Person,
} from "../src/governance/pair";
function person(rows: number, enabled = true): Person {
  return {
    target: {
      key: "user-1",
      name: "甲",
      primary: "",
      code: "A",
      organization: "",
      verified: true,
    },
    range: {
      source: "个人",
      reasons: [],
      enabled,
      rows,
      hidden: [],
      masked: [],
      metrics: [],
      terms: [],
    },
    minimum: null,
    globalReason: "",
    dependentHidden: [],
  };
}
function sample(): PairResult {
  return {
    checkedAt: "",
    definitions: true,
    comparison: {
      left: person(2),
      right: person(2),
      leftOnly: 1,
      common: 1,
      rightOnly: 1,
    },
  };
}
it("总数相等时仍提示范围变化，并区分无数据和拒绝访问", () => {
  const p = sample().comparison;
  expect(explainRows(p)).toContain("实际记录不同");
  p.leftOnly = 0;
  p.rightOnly = 0;
  p.common = 2;
  expect(explainRows(p)).toContain("记录相同");
  p.left = person(0);
  p.right = person(0);
  p.common = 0;
  expect(explainRows(p)).toContain("没有可见记录");
  p.right = person(0, false);
  expect(explainRows(p)).toContain("一方被拒绝");
});
it("依赖隐藏与直接隐藏分列，区分指标与同名术语", () => {
  const data = sample();
  const { left, right } = data.comparison;
  left.range.hidden = ["金额"];
  left.dependentHidden = ["金额"];
  left.range.masked = ["仓库"];
  left.range.metrics = ["净值"];
  right.range.terms = ["净值"];
  right.range.hidden = ["金额"];
  const items = ledger(data, ["仓库", "金额", "SKU"]);
  expect(items.map((i) => [i.left, i.right])).toEqual([
    ["脱敏", "可见"],
    ["依赖隐藏", "隐藏"],
    ["可见", "可见"],
    ["可用", "不可用"],
    ["不可用", "可用"],
  ]);
  expect(filterLedger(items, "全部", true, "")).toHaveLength(4);
  expect(filterLedger(items, "字段", false, " skU ")).toHaveLength(1);
  expect(filterLedger(items, "术语", true, "净")).toHaveLength(1);
});
it("缺少定义读取权限时只展示字段，拒绝访问不会误报字段可见", () => {
  const data = sample();
  data.definitions = false;
  data.comparison.left = person(0, false);
  data.comparison.right.range.metrics = ["件数"];
  expect(ledger(data, ["库房"])).toEqual([
    { category: "字段", name: "库房", left: "不可访问", right: "可见" },
  ]);
});
