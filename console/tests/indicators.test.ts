import { it, expect } from "vitest";
import {
  fresh,
  countBreakdown,
  dimensionCount,
  effectState,
  differenceText,
  type Line,
  readAliases,
  periodText,
  warning,
  statusAt,
  axes,
  includes,
  explain,
  diff,
  type Plan,
} from "../src/indicators";
import type { ModelField } from "../src/datasets";
it("影响试算区分数值变化、显示精度内相同、缺值和不兼容，百分比差额使用百分点", () => {
  const after = {} as Line;
  expect(effectState({ after, delta: "0.00" })).toBe("无变化");
  expect(effectState({ after, delta: "-1.96" })).toBe("数值变化");
  expect(effectState({ after, delta: null })).toBe("缺值");
  expect(effectState({ after: null, delta: null })).toBe("需调整");
  expect(differenceText({ unit: "%", delta: "45.79" })).toBe("+45.79 个百分点");
  expect(differenceText({ unit: "元/件", delta: "-1.96" })).toBe("-1.96 元/件");
  expect(differenceText({ unit: "件", delta: null })).toBe("—");
  expect(differenceText({ unit: "件", delta: "0" })).toBe("0 件");
});
const fields: ModelField[] = [
  { label: "库存量", role: "number", op: "sum" },
  { label: "仓库", role: "text", op: "sum" },
  { label: "档位", role: "text", op: "sum" },
];
const left: Plan = {
  id: "money1",
  rule: {
    ...fresh(fields),
    left: "库存金额",
    code: "money",
    name: "库存总额",
    unit: "元",
  },
  version: 1,
  left: null,
  right: null,
};
it("计数口径区分重复记录与分组重叠，旧版结果不虚构计数", () => {
  const plan: Plan = {
    ...left,
    rule: { ...left.rule, left: "仓库", op: "distinct" },
  };
  expect(explain(plan)).toBe("仓库 · 去重计数");
  expect(dimensionCount("nonempty")).toBe(true);
  expect(dimensionCount("count")).toBe(false);
  const row: Line = {
    label: "普通",
    left: null,
    right: null,
    value: "2",
    rows: 4,
    note: "",
    tally: { present: 3, distinct: 2 },
  };
  const total = {
    ...row,
    label: "合计",
    rows: 5,
    tally: { present: 4, distinct: 2 },
  };
  expect(
    countBreakdown({
      group: "档位",
      total,
      groups: [
        row,
        {
          ...row,
          label: "重点",
          rows: 1,
          value: "1",
          tally: { present: 1, distinct: 1 },
        },
      ],
    }),
  ).toEqual({ present: 4, distinct: 2, missing: 1, repeated: 2, groupSum: 3 });
  expect(
    countBreakdown({
      group: "",
      total: { ...row, tally: undefined },
      groups: [],
    }),
  ).toBeUndefined();
});
it("指标别名保留重复项供核对，并按版本显示增删", () => {
  const aliases = readAliases(" 总货值；存货值, 库存货值，库存值;总货值、  ");
  expect(aliases).toEqual(["总货值", "存货值", "库存货值", "库存值", "总货值"]);
  const updated = {
    ...left,
    rule: { ...left.rule, aliases: ["存货值", "库值"] },
  };
  expect(diff(left, updated)).toEqual([
    { key: "同义词", old: "无", now: "存货值、库值" },
  ]);
  expect(diff(updated, left)[0].now).toBe("无");
});
const start = "2031-05-10T09:00",
  end = "2031-05-11T09:00";
it("指标排期按北京时间左闭右开，旧版默认长期有效", () => {
  const rule = { ...left.rule, validity: { start, end } };
  expect(statusAt(rule, "2031-05-10T08:59")).toBe("待生效");
  expect(statusAt(rule, start)).toBe("生效中");
  expect(statusAt(rule, end)).toBe("已到期");
  expect(periodText(left.rule)).toContain("长期");
  expect(diff(left, { ...left, rule }).map((x) => x.key)).toEqual(["有效期"]);
});
it("提醒排期空档与过期，连续接替不误报", () => {
  const rule = { ...left.rule, validity: { start, end } };
  const at = "2031-05-08T09:00";
  const old = (until: string) => ({
    ...left,
    rule: { ...left.rule, validity: { start: "", end: until } },
  });
  expect(warning(rule, at, old(start))).toContain("继续使用");
  expect(warning(rule, at, old("2031-05-09T08:00"))).toContain("暂停供数");
  expect(warning(rule, end)).toContain("已过");
  expect(
    warning({ ...rule, validity: { start: end, end: start } }, at),
  ).toContain("晚于");
});
const right: Plan = {
  id: "qty2",
  rule: {
    ...fresh(fields),
    code: "qty",
    name: "在库件数",
    unit: "件",
    axes: ["仓库"],
  },
  version: 2,
  left: null,
  right: null,
};
const price: Plan = {
  id: "unit",
  version: 1,
  rule: {
    ...fresh(fields),
    name: "综合单价",
    code: "unit",
    left: "money1",
    right: "qty2",
    unit: "元/件",
    op: "divide",
  },
  left,
  right,
};
it("共同维度和下游依赖使用锁定的指标版本", () => {
  expect(axes(fields, left, right)).toEqual(["仓库"]);
  expect(includes(price, "money")).toBe(true);
  expect(includes(left, "unit")).toBe(false);
  expect(explain(price)).toBe("库存总额 v1 ÷ 在库件数 v2");
});
it("复核显示公式与精度变化，纯维度可按记录数建指标", () => {
  expect(fresh(fields.slice(1)).op).toBe("count");
  expect(
    diff(price, {
      ...price,
      rule: { ...price.rule, scale: 3 },
      right: { ...right, version: 3 },
    }).map((r) => r.key),
  ).toEqual(["公式", "小数位"]);
});
