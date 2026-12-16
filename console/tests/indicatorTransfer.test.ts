import { expect, it } from "vitest";
import {
  adapt,
  ordering,
  pairs,
  problem,
  progress,
} from "../src/indicatorTransfer";
import { fresh, type Plan, type Workspace } from "../src/indicators";
import type { ModelField } from "../src/datasets";
const f = (label: string, role = "text"): ModelField => ({
  label,
  role,
  op: "sum",
});
const old = [f("金额", "number"), f("仓库"), f("分类")];
const fields = [f("金额", "number"), f("库区"), f("分类", "month")];
function plan(code: string): Plan {
  return {
    id: code + "1",
    version: 1,
    rule: {
      ...fresh(old),
      code,
      unit: "元",
      aliases: ["别名"],
      validity: { start: "", end: "2030-11-01T00:00" },
    },
    left: null,
    right: null,
  };
}
const a = plan("a"),
  b = plan("b");
const n = { ...a, id: "a2", rule: { ...a.rule, axes: ["库区"] } };
const s: Workspace = {
  live: { id: "", items: [] },
  registered: { id: "a2", items: [n] },
  version: 2,
  edit: true,
};
it("取数时间独立于适用维度，换版只能选同粒度的日期", () => {
  const p = plan("time");
  Object.assign(p.rule, { op: "lastAt", timeField: "盘点日", axes: [] });
  const m = pairs(
    p,
    s,
    { version: 1, items: [p], fields: [...old, f("盘点日", "day")] },
    [...fields, f("到货日", "day")],
  );
  expect(m[1].optional).toBe(false);
  expect(m[1].choices).toEqual([f("到货日", "day")]);
  m[1].to = "到货日";
  expect(adapt(p, s, m).timeField).toBe("到货日");
});
const source = { version: 1, items: [a, b], fields: old };
it("适用维度需逐项处理，同名异类不推荐，明确移除不改变原公式", () => {
  const m = pairs(a, s, source, fields);
  expect(m.map((p) => p.to)).toEqual(["金额", "", ""]);
  expect(problem(m)).toContain("未匹配");
  m[1].to = "库区";
  m[2].to = "库区";
  expect(problem(m)).toContain("合并");
  m[2].to = "@drop";
  expect(problem(m)).toBe("");
  expect(adapt(a, s, m)).toEqual({ ...a.rule, axes: ["库区"] });
  expect(a.rule.axes).toEqual(["仓库", "分类"]);
});
it("组合条件的字段和上游都换成新版，保留原值和逻辑层次", () => {
  const p = plan("c");
  p.left = a;
  Object.assign(p.rule, {
    left: a.id,
    op: "filter",
    axes: [],
    predicate: {
      mode: "and",
      values: [],
      groups: [
        { mode: "or", groups: [], values: [{ field: "仓库", value: "上海" }] },
      ],
    },
  });
  const m = pairs(p, s, source, fields);
  expect(m).toHaveLength(1);
  expect(m[0].optional).toBe(false);
  m[0].to = "库区";
  const result = adapt(p, s, m);
  expect(result.left).toBe("a2");
  expect(result.predicate?.groups[0].values[0]).toEqual({
    field: "库区",
    value: "上海",
  });
  expect(p.rule.predicate?.groups[0].values[0].field).toBe("仓库");
});
it("优先处理基础指标，复合指标必须等全部上游发布", () => {
  const p = plan("c");
  p.left = a;
  p.right = b;
  Object.assign(p.rule, { left: a.id, right: b.id, op: "divide" });
  expect(ordering([p, b, a])).toEqual([a, b, p]);
  expect(progress(p, s).name).toBe("待发布上游");
  const state = {
    ...s,
    registered: { id: "b2", items: [n, { ...b, id: "b2" }] },
  };
  expect(progress(p, state).name).toBe("可核对");
  const m = pairs(p, state, source, fields);
  m[0].to = "库区";
  m[1].to = "@drop";
  expect(adapt(p, state, m)).toMatchObject({ left: "a2", right: "b2" });
});
it("维度去重的统计源即使不用于分组也不可移除", () => {
  const p = plan("d");
  Object.assign(p.rule, { op: "distinct", left: "仓库", axes: [] });
  const m = pairs(p, s, source, fields);
  expect(m[0].optional).toBe(false);
  m[0].to = "库区";
  expect(adapt(p, s, m).left).toBe("库区");
});
