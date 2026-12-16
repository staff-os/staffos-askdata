import { expect, it } from "vitest";
import { drillIssue, returnTo, steps } from "../src/drill";
import { payload, start, type Result, type Editor } from "../src/canvas";
const base = {
  chart: "bar",
  width: 8,
  title: "按区",
  origin: "大区",
  drill: "城市",
  intent: { query: { group: "大区", column: "渠道" }, filters: [] },
} as unknown as Result;
it("重开旧单级版本不增加属性，新版本的数组不影响原作品", () => {
  const w = start("日常", "1", [base]);
  expect(steps(w.widgets[0])).toEqual(["城市"]);
  expect(payload(w).widgets[0]).not.toHaveProperty("levels");
  const original = { ...base, levels: ["门店", "品类"] };
  const edit = start("日常", "1", [original]);
  edit.widgets[0].levels?.reverse();
  expect(payload(edit).widgets[0].levels).toEqual(["品类", "门店"]);
  expect(original.levels).toEqual(["门店", "品类"]);
});
it("不可见字段、重复维度、列冲突和超过四个筛选均阻止保存", () => {
  const axes = ["大区", "城市", "门店", "品类", "渠道", "日期"];
  const w: Editor = { ...base, levels: ["门店"] };
  expect(drillIssue(w, axes)).toBe("");
  for (const field of ["隐藏", "渠道", "城市", "大区"])
    expect(drillIssue({ ...w, levels: [field] }, axes)).toBeTruthy();
  expect(
    drillIssue(
      {
        ...w,
        levels: ["门店", "品类", "日期"],
        intent: { ...w.intent, filters: [{ field: "渠道", value: "直营" }] },
      },
      axes,
    ),
  ).toContain("四个");
});
it("回到城市只撤回城市及下级，保留其他维度和顺序", () => {
  const order = ["大区", "城市", "门店", "品类"];
  const path = ["门店", "大区", "渠道", "城市"].map((field) => ({
    field,
    value: "A",
  }));
  expect(returnTo(path, order, "城市")).toEqual([path[1], path[2]]);
  expect(returnTo(path, order, "大区")).toEqual([path[2]]);
  expect(returnTo(path, order, "无效")).toBe(path);
});
