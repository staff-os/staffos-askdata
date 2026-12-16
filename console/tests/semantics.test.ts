import { describe, expect, it } from "vitest";
import {
  blank,
  type Entry,
  tree,
  matches,
  impact,
  differences,
} from "../src/semantics/book";
function event(key: string, domain: string, dependencies: Entry[] = []): Entry {
  return {
    id: key,
    rule: { ...blank(domain), name: "门店净额", key, aliases: ["零售业绩"] },
    version: 1,
    state: "已发布",
    dependencies,
  };
}
describe("业务语义目录", () => {
  it("归并三级业务域并按路径边界查同义词", () => {
    const a = event("a", "经营/国内/门店"),
      b = event("b", "经营/海外");
    expect(tree([a, b])).toContainEqual(["经营", 2]);
    expect(matches(a.rule, "经营/国", "零售")).toBe(false);
    expect(matches(a.rule, "经营/国内", "零售")).toBe(true);
  });
  it("字段影响递归到下游并对多个版本去重", () => {
    const a = event("a", "经营"),
      b = event("b", "财务", [a]),
      c = event("c", "核算", [b]);
    expect(impact([a, a, b, c, event("d", "售后")], a.rule)).toEqual([
      { key: "a", type: "直接" },
      { key: "b", type: "间接" },
      { key: "c", type: "间接" },
    ]);
  });
  it("条件和责任人分别呈现修改前后内容", () => {
    const r = blank("经营");
    expect(
      differences(
        { ...r, condition: { field: "region", value: "华东" }, owner: "运营" },
        r,
      ),
    ).toEqual([
      { label: "生效条件", from: "—", to: "华东" },
      { label: "责任人", from: "—", to: "运营" },
    ]);
  });
});
