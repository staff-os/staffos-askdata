import { expect, it } from "vitest";
import {
  baseTerms,
  edited,
  headers,
  status,
  type Line,
} from "../src/termImport";
import { fresh } from "../src/vocabulary";
it("只清理创建时空白的占位词条，保留正在编辑的内容", () => {
  const term = fresh([]);
  expect(baseTerms([term], [])).toEqual([]);
  term.description = "待填名称";
  expect(baseTerms([term], [])).toEqual([term]);
  expect(headers).toHaveLength(21);
  expect(headers.slice(6, 9)).toEqual(["条件字段1", "条件值1", "附加值1"]);
  expect(headers.slice(-3)).toEqual(["负责人", "示例问法", "反例"]);
  expect(new Set(headers).size).toBe(21);
});
it("勾选变更会让上一次核对失效，重名不默认更新", () => {
  const a: Line = {
    number: 2,
    name: "货值",
    issue: "",
    term: fresh([]),
    same: false,
    included: true,
  };
  const b: Line = { ...a, number: 3, previous: fresh([]), included: false };
  expect(status(a)).toBe("新增");
  expect(status(b)).toBe("更新");
  expect(status({ ...b, same: true })).toBe("一致");
  expect(status({ ...b, issue: "字段无效" })).toBe("需修正");
  expect(edited([a, b], [2])).toBe(false);
  expect(edited([a, b], [3, 2])).toBe(true);
  expect(edited([a, b], [])).toBe(true);
});
