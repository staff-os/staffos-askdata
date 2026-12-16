import { expect, it } from "vitest";
import { defaults, match, issue, transfer } from "../src/boardRenewal";
const fields = [
  { label: "库区", role: "text", op: "sum" as const },
  { label: "库存", role: "number", op: "sum" as const },
];
const col = {
  label: "仓库",
  role: "text",
  uses: ["分组", "筛选"],
  values: ["甲", "乙"],
};
const source = {
  columns: [col, { ...col, label: "库存", role: "number", values: [] }],
  options: { 库区: ["甲", "丙"] },
  before: [],
};
it("仅匹配同名同角色，替换仅限失效值", () => {
  const rows = defaults(source, fields);
  expect(rows.map((r) => r.next)).toEqual(["", "库存"]);
  expect(issue(col, rows[0], rows)).toContain("选择");
  rows[0] = match(col, source, "库区");
  expect(rows[0].replacements).toEqual([{ old: "乙", next: "" }]);
  expect(issue(col, rows[0], rows)).toContain("补齐");
  rows[0].replacements[0].next = "甲";
  expect(issue(col, rows[0], rows)).toContain("重复");
  rows[0].replacements[0].next = "丙";
  expect(issue(col, rows[0], rows)).toBe("");
  expect(transfer(rows)).toEqual({
    mapping: { 仓库: "库区", 库存: "库存" },
    values: { 仓库: { 乙: "丙" } },
  });
});
it("同名异类不匹配，禁止两列合并", () => {
  const rows = defaults(source, [{ ...fields[1], role: "text" }]);
  expect(rows.every((r) => !r.next)).toBeTruthy();
  rows.forEach((r) => (r.next = "库区"));
  expect(issue(col, rows[0], rows)).toContain("字段重复");
});
