import { expect, it } from "vitest";
import { arithmetic, filterTrace, type Proof } from "../src/datasetBasis";
import type { Answer } from "../src/vocabulary";
import type { Turn } from "../src/dialogue";
it("复核有效数、零、空值和计数时保留服务端精度", () => {
  const p = {
    operation: "avg",
    total: "4503599627370496.505",
    rows: 3,
    valid: 2,
    sum: "9007199254740993.01",
  } as Proof;
  expect(arithmetic(p)).toBe("9007199254740993.01 ÷ 2 → 4503599627370496.505");
  expect(arithmetic({ ...p, valid: 0, total: null })).toContain("均为空");
  expect(arithmetic({ ...p, rows: 0, valid: 0, total: null })).toContain(
    "没有符合",
  );
  expect(arithmetic({ ...p, operation: "sum", total: "0" })).toContain(
    "合计 0",
  );
  expect(arithmetic({ ...p, operation: "count" })).toContain("共 3 行");
});
it("公式显示实际操作数、百分比换算和异常原因", () => {
  const p = {
    operation: "percent",
    rows: 3,
    valid: null,
    total: "33.33",
  } as Proof;
  const calc = {
    report: { total: { left: "1", right: "3", note: "" } },
  } as Answer["calculation"];
  expect(arithmetic(p, calc)).toBe("1 ÷ 3 × 100 → 33.33");
  calc!.report.total.note = "分母为零";
  expect(arithmetic({ ...p, total: null }, calc)).toBe("分母为零");
});
it("分开追踪词条固定条件和手选值，不丢失已移除或带标点的条件", () => {
  const a = { field: "仓库", value: "上海,甲" },
    b = { field: "货值档", value: "重点" };
  const before = {
    query: { measure: "金额", group: "", op: "sum", condition: a },
    filters: [b, { field: "地区", value: "华东" }],
  } satisfies Turn["intent"];
  const after = {
    query: before.query,
    filters: [
      { ...b, value: "普通" },
      { field: "渠道", value: "门店" },
    ],
  };
  expect(
    filterTrace(after, before).map((x) => [x.status, x.value, x.locked]),
  ).toEqual([
    ["沿用", "上海,甲", true],
    ["替换", "重点 → 普通", false],
    ["新增", "门店", false],
    ["已移除", "华东", false],
  ]);
  expect(filterTrace(after, null).every((x) => x.status === "本步")).toBe(true);
});
