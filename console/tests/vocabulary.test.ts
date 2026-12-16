import { directory, relocation, pathError } from "../src/termDomains";
import { it, expect } from "vitest";
import {
  replayValue,
  type Answer,
  assignConditions,
  slots,
  conditions,
  fresh,
  matching,
  rule,
  example,
  different,
} from "../src/vocabulary";
import { summary } from "../src/dialogue";
import type { ModelField } from "../src/datasets";
const fields: ModelField[] = [
  { label: "库存金额", role: "number", op: "sum" },
  { label: "仓库", role: "text", op: "sum" },
];
it("使用审核的示例，可检索负责人并识别仅反例改变", () => {
  const guide = {
    owner: "仓储组",
    question: "按仓库统计货值",
    counterexample: "件数另查",
  };
  const term = { ...basic, guide };
  expect(example(term, fields)).toBe(guide.question);
  expect(matching(term, "仓储组")).toBe(true);
  expect(
    different(
      [term],
      [{ ...term, guide: { ...guide, counterexample: "数量另查" } }],
    ),
  ).toHaveLength(1);
});
const basic = {
  ...fresh(fields),
  name: "货值",
  aliases: ["库存价值"],
  domain: "供应链",
  objectName: "库存批次",
};
it("按完整业务域段统计，迁移保留相对路径和原始词条", () => {
  const rows = [
    "供应链/仓储",
    "供应链/仓储/计价",
    "供应链/仓储服务",
    "运营/库存/数量",
    "",
  ].map((domain) => ({ ...basic, domain }));
  expect(directory(rows).map((p) => [p.path, p.count])).toEqual([
    ["供应链", 3],
    ["供应链/仓储", 2],
    ["供应链/仓储/计价", 1],
    ["供应链/仓储服务", 1],
    ["运营", 1],
    ["运营/库存", 1],
    ["运营/库存/数量", 1],
  ]);
  const plan = relocation(rows, "供应链/仓储", "运营/库存");
  expect(plan.error).toBe("");
  expect(plan.merge).toBe(true);
  expect(plan.moves.map((m) => [m.i, m.to])).toEqual([
    [0, "运营/库存"],
    [1, "运营/库存/计价"],
  ]);
  expect(rows[0].domain).toBe("供应链/仓储");
  expect(relocation(rows, "供应链/仓储", "仓储").merge).toBe(false);
  for (const dest of [
    "供应链/仓储",
    "供应链/仓储/销售",
    "运营/仓库/库存",
    "运营//库存",
    " 运营",
    "运营/",
    "仓".repeat(25),
    "仓\t库",
  ])
    expect(relocation(rows, "供应链/仓储", dest).error).toBeTruthy();
  expect(pathError(Array(3).fill("仓".repeat(24)).join("/"))).toBe("");
  expect(relocation(rows, "", "销售").error).toBeTruthy();
  expect(
    relocation(
      [...rows, { ...basic, domain: "供应链//库存" }],
      "供应链",
      "采购",
    ).error,
  ).toBeTruthy();
});
it("版本比较区分零、无数值和无法识别", () => {
  expect(replayValue({ answer: { total: "0" } as Answer, error: null })).toBe(
    "0",
  );
  expect(replayValue({ answer: { total: null } as Answer, error: null })).toBe(
    "无有效数值",
  );
  expect(replayValue({ answer: null, error: "说法已移除" })).toBe("说法已移除");
});
it("恢复差异从当前版指向目标版，保留移除与说明变更", () => {
  const old = {
    ...basic,
    description: "仅上海",
    condition: { field: "仓库", value: "上海" },
  };
  const diff = different(
    [basic, { ...basic, name: "新增用语" }],
    [old, { ...basic, name: "旧版术语" }],
  );
  expect(diff.map((x) => x.status)).toEqual(["修改", "新增", "移除"]);
  expect(diff[0]?.current?.description).toBe("仅上海");
  expect(different([old], [old])).toHaveLength(0);
});
const depot = { ...fresh(fields, basic), field: "仓库", name: "库房" };
it("术语示例按公开字段类型生成并支持别名检索", () => {
  expect(example(basic, fields)).toBe("货值是多少");
  expect(example(depot, fields)).toBe("按库房统计记录数");
  expect(matching(basic, "价值")).toBe(true);
  expect(matching(depot, "供应链")).toBe(true);
  expect(depot.aliases).toEqual([]);
});
it("审核逐条比较变更并保留条件", () => {
  const next = { ...basic, condition: { field: "档位", value: "重点" } };
  expect(rule(next)).toBe("库存金额 · 档位 = 重点");
  expect(different([basic, depot], [next]).map((d) => d.status)).toEqual([
    "修改",
    "移除",
  ]);
  expect(different([basic], [basic, depot]).map((d) => d.status)).toEqual([
    "新增",
  ]);
});

it("逐项保留同组值、续接顺序和复核差异", () => {
  const term = { ...basic };
  assignConditions(term, [
    { field: "仓库", value: "上海", also: ["杭州", "南京"] },
    { field: "档位", value: "普通" },
  ]);
  expect(rule(term)).toBe(
    "库存金额 · 仓库 属于 「上海」或「杭州」或「南京」 且 档位 = 普通",
  );
  expect(slots(term).map((c) => [c.value, c.extra])).toEqual([
    ["上海", false],
    ["杭州", true],
    ["南京", true],
    ["普通", false],
  ]);
  expect(matching(term, "南京")).toBe(true);
  const other = {
    ...term,
    condition: { field: "仓库", value: "上海", also: ["杭州"] },
  };
  expect(different([term], [other])).toHaveLength(1);
});
it("完整显示所有固定条件，第二项修改也产生复核差异", () => {
  const term = { ...basic };
  const first = { field: "档位", value: "普通" };
  const second = { field: "仓库", value: "上海" };
  assignConditions(term, [first, second]);
  expect(rule(term)).toBe("库存金额 · 档位 = 普通 且 仓库 = 上海");
  const changed = { ...term, additional: [{ ...second, value: "杭州" }] };
  expect(different([term], [changed])).toHaveLength(1);
  const query = {
    group: "仓库",
    measure: "库存金额",
    op: "sum",
    condition: first,
    hits: [{ term, word: "货值" }],
  };
  expect(summary({ intent: { query, filters: [] } })).toContain(
    "档位=普通 · 仓库=上海",
  );
  assignConditions(term, conditions(term).slice(1));
  expect(term.condition).toEqual(second);
  expect(term).not.toHaveProperty("additional");
  assignConditions(term, []);
  expect(rule(term)).toBe("库存金额");
});
