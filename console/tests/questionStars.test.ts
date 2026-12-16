import { expect, it } from "vitest";
import { findStars, changes, type Starred } from "../src/questionStars";

const item: Starred = {
  id: "1",
  time: "",
  version: 1,
  review: true,
  proof: "a",
  intent: {
    query: {
      measure: "库存量",
      group: "库区",
      op: "sum",
      condition: { field: "仓库", value: "上海仓" },
    },
    filters: [{ field: "档位", value: "重点", exclude: true }],
    rank: { order: "desc", limit: 1 },
  },
};
const invalid = { ...item, id: "2", intent: null, proof: null };
it("同时检索固定条件、排除、排名与版本", () => {
  expect(findStars([item, invalid], " V1 上海 排除 重点 最高 1 ")).toEqual([
    item,
  ]);
  expect(findStars([item, invalid], " v2 ")).toEqual([]);
  expect(findStars([item, invalid], "  ")).toEqual([item, invalid]);
});
it("搜索默认汇总和指标别名，保留原计划", () => {
  const intent = item.intent!;
  const alias = {
    ...item,
    intent: {
      ...intent,
      query: { ...intent.query, indicatorAlias: "现存件数", op: "" },
    },
  };
  expect(
    findStars([item, alias, invalid], "合计 现存件数", [
      { label: "库存量", role: "number", op: "sum" },
    ]),
  ).toEqual([alias]);
  expect(alias.intent.query.op).toBe("");
});
it("区分失效、同版收权与换版", () => {
  expect(changes(invalid, 2)).toBe("条件已不可用");
  expect(changes(item, 2)).toBe("v1 → v2");
  expect(changes(item, 1)).toBe("范围或口径待核对");
  expect(changes({ ...item, review: false }, 1)).toBe("可提问");
});
