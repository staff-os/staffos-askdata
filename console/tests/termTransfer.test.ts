import { it, expect } from "vitest";
import { matches, describe } from "../src/termTransfer";
import { fresh } from "../src/vocabulary";
import type { ModelField } from "../src/datasets";
const field = (label: string, role: string): ModelField => ({
  label,
  role,
  op: "sum",
});
const old = [
  field("金额", "number"),
  field("仓库", "text"),
  field("时间", "day"),
  field("其他", "month"),
];
const t = {
  ...fresh(old),
  condition: { field: "仓库", value: "杭州" },
  additional: [{ field: "时间", value: "2026-01-02" }],
};
it("主字段和组合条件共用对照，未引用字段不干扰", () => {
  const rows = matches([t, t], old, old);
  expect(rows.map((r) => r.target)).toEqual(["金额", "仓库", "时间"]);
  expect(rows.map((r) => r.count)).toEqual([2, 2, 2]);
  expect(old.map(describe)).toEqual([
    "度量 · 合计",
    "文本维度",
    "日期 · 日",
    "日期 · 月",
  ]);
});
it("聚合、标签、日期粒度变化均需重选，不推荐异类字段", () => {
  const rows = matches([t], old, [
    { ...old[0], op: "avg" },
    field("库区", "text"),
    field("时间", "month"),
  ]);
  expect(rows.map((r) => r.target)).toEqual(["", "", ""]);
  expect(rows.map((r) => r.choices.map((f) => f.label))).toEqual([
    ["金额"],
    ["库区"],
    [],
  ]);
  expect(rows.map((r) => r.issue)).toEqual([
    "默认聚合已变化",
    "字段已改名或移除",
    "角色已变化",
  ]);
});
