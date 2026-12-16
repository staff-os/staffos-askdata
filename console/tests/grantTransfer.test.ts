import { expect, it } from "vitest";
import {
  drop,
  fieldIssue,
  mapFields,
  missingValues,
  replacements,
} from "../src/governance/grantTransfer";
import { blank, type GrantSource } from "../src/governance/scopes";
import type { ModelField } from "../src/datasets";
const f = (label: string, role = "text"): ModelField => ({
  label,
  role,
  op: "sum",
});
const row = { field: "地区", values: ["上海", "杭州"] };
const old: GrantSource = {
  version: 1,
  codes: [],
  fields: [f("地区"), f("仓库"), f("金额", "number")],
  rules: [
    {
      ...blank("org-5"),
      rows: [row],
      masked: ["地区"],
      alternatives: [[{ field: "仓库", values: ["北仓"] }]],
    },
    { ...blank("user-6"), rows: [row], hidden: ["金额"] },
  ],
};
it("同角色预选，行条件包括其他分组，隐藏和脱敏引用单独计数", () => {
  const pairs = mapFields(old, [f("地区"), f("库区"), f("金额", "month")]);
  expect(pairs.map((p) => p.target)).toEqual(["地区", "", ""]);
  expect(pairs[0].masked).toBe(1);
  expect(pairs[1].required).toEqual(["北仓"]);
  expect(pairs[2].hidden).toBe(1);
  pairs[1].target = drop;
  expect(fieldIssue(pairs)).toContain("仓库");
  pairs[1].target = "地区";
  expect(fieldIssue(pairs)).toContain("不能");
  pairs[1].target = "库区";
  pairs[2].target = drop;
  expect(fieldIssue(pairs)).toBe("");
});
it("原值去重，只修复已消失的值，保留同名值", () => {
  const p = mapFields(old, old.fields);
  const missing = missingValues(p, {
    地区: ["上海", "杭州新区"],
    仓库: ["北仓"],
  });
  expect(missing.map((m) => m.old)).toEqual(["杭州"]);
  missing[0].value = "杭州新区";
  expect(replacements(missing)).toEqual({ 地区: { 杭州: "杭州新区" } });
});
it("同一个值出现在不同维度时分别处理", () => {
  const p = mapFields(old, old.fields);
  p[1].required = ["杭州"];
  const missing = missingValues(p, { 地区: ["上海"], 仓库: [] });
  missing[0].value = "杭州市";
  missing[1].value = "南仓";
  expect(replacements(missing)).toEqual({
    地区: { 杭州: "杭州市" },
    仓库: { 杭州: "南仓" },
  });
});
