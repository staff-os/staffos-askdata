import { it, expect } from "vitest";
import {
  availableFields,
  blankSide,
  fieldCheck,
  validSide,
} from "../src/datasets";
const col = (name: string) => ({
  name,
  description: "",
  type: "text",
  primary: false,
});
it("强制使用已有租户列，不能将它选为分析字段", () => {
  const left = blankSide();
  left.columns = ["tenant_id", "qty"].map(col);
  left.ref.dedicated = true;
  expect(validSide(left, false)).toBe(false);
  left.ref.tenant = "tenant_id";
  expect(validSide(left, false)).toBe(true);
  expect(validSide(left, true)).toBe(false);
  left.ref.key = "tenant_id";
  expect(validSide(left, true)).toBe(false);
  expect(availableFields(left, undefined, []).map((f) => f.column)).toEqual([
    "qty",
  ]);
});
it("同名列按表区分，新字段默认关闭，拒绝重名和内置名称", () => {
  const left = blankSide();
  left.columns = ["qty"].map(col);
  const pair = availableFields(left, left, []);
  expect(pair.map((f) => f.right)).toEqual([false, true]);
  expect(pair.every((f) => !f.role)).toBe(true);
  expect(fieldCheck(pair)).toContain("重复");
  pair[0].label = "记录数";
  expect(fieldCheck(pair)).toContain("记录数");
  pair[0].label = "总量";
  expect(fieldCheck(pair)).toBe("");
  expect(availableFields(left, undefined, pair)[0].label).toEqual("总量");
});
