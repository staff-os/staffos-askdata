import { it, expect } from "vitest";
import {
  affected,
  route,
  upstream,
  type Origin,
  type TraceField,
} from "../src/lineage";
import { fresh } from "../src/vocabulary";

const input = {
  label: "单价",
  source: "a",
  column: "price",
  role: "input",
  dependencies: [],
};
const fields: TraceField[] = [
  input,
  { ...input, label: "原价" },
  { ...input, label: "其他", source: "b" },
  { label: "金额", role: "number", dependencies: ["单价"] },
  { label: "档", role: "text", dependencies: ["金额", "单价"] },
];
it("多步计算对相同输入去重，失效绑定不猜来源", () => {
  expect(upstream(fields, "档").map((f) => f.label)).toEqual([
    "档",
    "金额",
    "单价",
  ]);
  expect(upstream(fields, "旧名")).toEqual([]);
});
it("反查包含额外条件和同列别名，排除异表同名列", () => {
  const term = { ...fresh([]), field: "其他" };
  const terms = [
    term,
    {
      ...term,
      condition: { field: "其他", value: "甲" },
      additional: [{ field: "档", value: "普通" }],
    },
    { ...term, field: "原价" },
  ];
  expect(affected(terms, fields, input).map((t) => t.via)).toEqual([
    "条件 2 · 档",
    "主字段 · 原价",
  ]);
});
it("从主表顺序列出祖先，不混入其他分支", () => {
  const sources = [
    { id: "a" },
    { id: "b", parent: "a" },
    { id: "c", parent: "b" },
    { id: "d", parent: "a" },
  ] as Origin[];
  expect(route(sources, "c").map((s) => s.id)).toEqual(["a", "b", "c"]);
});
