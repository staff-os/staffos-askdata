import { expect, it } from "vitest";
import { sameView, duplicate, describe } from "../src/boardViews";
import {
  ranked,
  validLimit,
  start,
  type Result,
  cascade,
  options,
  change,
  sameValues,
  withPeriod,
  filters,
  shelf,
  tile,
  payload,
  type Entry,
} from "../src/canvas";
import { summary, type Turn } from "../src/dialogue";
it("日期范围按路径替换，双向保留其他维度，默认视图区分首尾", () => {
  const day = { field: "日期", value: "2026-12-01", through: "2026-12-31" };
  const location = { field: "仓库", value: "甲" };
  const base = [{ field: day.field, value: day.value }, location];
  expect(withPeriod(base, day, "path")).toEqual([day]);
  const both = withPeriod(base, day, "mutual");
  expect(both).toEqual([day, location]);
  expect(cascade("mutual", both)).toEqual({
    mode: "mutual",
    order: ["日期", "仓库"],
    through: { 日期: day.through },
  });
  expect(filters(both)).toEqual({ 日期: day.value, 仓库: "甲" });
  expect(sameValues(day, [day.value])).toBe(false);
  const v = { key: "r", title: "十二月", mode: "mutual" as const, path: both };
  expect(sameView(v, both, "mutual")).toBe(true);
  expect(sameView(v, base, "mutual")).toBe(false);
  expect(
    sameView(v, [{ ...day, through: "2026-12-30" }, location], "mutual"),
  ).toBe(false);
  expect(describe(both, "mutual")).toContain("2026-12-01 至 2026-12-31");
});
it("整组选择保留原值、维度顺序与联动模式，顺序变化不改变个人视图", () => {
  const both = change([], "仓库", ["甲,南=1", "乙"]);
  const constrained = change(both, "档位", "普通");
  expect(filters(constrained)).toEqual({ 仓库: "甲,南=1", 档位: "普通" });
  expect(cascade("mutual", constrained)).toEqual({
    mode: "mutual",
    order: ["仓库", "档位"],
    also: { 仓库: ["乙"] },
  });
  expect(sameValues(both[0], ["乙", "甲,南=1"])).toBe(true);
  expect(sameValues(both[0], ["甲,南=1"])).toBe(false);
  const saved = {
    key: "1",
    title: "两仓",
    mode: "mutual" as const,
    path: constrained,
  };
  expect(
    sameView(
      saved,
      change(constrained, "仓库", ["乙", "甲,南=1"], "mutual"),
      "mutual",
    ),
  ).toBe(true);
  expect(
    sameView(saved, change(constrained, "仓库", "甲,南=1", "mutual"), "mutual"),
  ).toBe(false);
  expect(describe(constrained, "path")).toContain("包含「甲,南=1」、「乙」");
  expect(change(constrained, "仓库", "乙")).toEqual([
    { field: "仓库", value: "乙" },
  ]);
  expect(change(constrained, "仓库", [], "mutual")).toEqual([constrained[1]]);
});
it("历史记录的排名可带入看板，组件改动不回写问数", () => {
  const turn = {
    id: "rank",
    intent: {
      query: { measure: "库存", op: "sum", group: "门店", condition: null },
      filters: [],
      rank: { order: "asc", limit: 3 },
    },
  } as Turn;
  expect(summary(turn)).toContain("最低 3 组");
  const widget = tile(turn);
  expect(widget.display).toEqual(turn.intent.rank);
  widget.display!.limit = 8;
  expect(turn.intent.rank?.limit).toBe(3);
  expect(widget.intent.rank).toBeUndefined();
  expect(tile(turn, "card").display).toBeUndefined();
});
it("个人视图按联动顺序和模式匹配，重命名时只排除自己", () => {
  const path = [
    { field: "仓库", value: "上海" },
    { field: "档位", value: "重点" },
  ];
  const view = { key: "k", title: "A仓", mode: "path" as const, path };
  expect(sameView(view, path, "path")).toBe(true);
  expect(sameView(view, [...path].reverse(), "path")).toBe(false);
  expect(sameView(view, path, "mutual")).toBe(false);
  expect(describe(path, "path")).toBe("仓库 = 上海 → 档位 = 重点");
  expect(duplicate([view], " a仓 ")).toBe(true);
  expect(duplicate([view], "A仓", "k")).toBe(false);
});
it("排名保留超大数值精度，稳定处理并列、负值和空值", () => {
  const groups = [
    null,
    "9007199254740992.01",
    "-1",
    "9007199254740992.02",
    "-1.00",
    "0",
  ].map((value, i) => ({ value, label: String(i), rows: 1 }));
  expect(ranked(groups)).toBe(groups);
  const display = { order: "desc" as const, limit: 2 };
  expect(ranked(groups, display).map((g) => g.label)).toEqual(["3", "1"]);
  expect(ranked(groups, display, true).map((g) => g.label)).toEqual([
    "3",
    "1",
    "5",
    "2",
    "4",
    "0",
  ]);
  expect(
    ranked(groups, { order: "asc", limit: null }).map((g) => g.label),
  ).toEqual(["2", "4", "5", "1", "3", "0"]);
  expect(groups[0].value).toBeNull();
  expect([0, 0.5, 101, NaN].some(validLimit)).toBe(false);
  expect([null, 1, 100].every(validLimit)).toBe(true);
});
it("编辑副本的排名不影响原版，指标卡不提交排名", () => {
  const original = {
    chart: "bar",
    title: "库存",
    display: { order: "asc", limit: 1 },
  } as Result;
  const copy = start("仓库", "board", [original]);
  copy.widgets[0].display!.limit = 3;
  expect(payload(copy).widgets[0].display).toEqual({ order: "asc", limit: 3 });
  expect(original.display?.limit).toBe(1);
  copy.widgets[0].chart = "card";
  expect(payload(copy).widgets[0]).not.toHaveProperty("display");
});
it("替换上层路径清除下层，清空不改变原条件", () => {
  const a = change([], "仓库", "上海");
  const b = change(a, "货值档", "普通");
  expect(filters(change(b, "仓库", "杭州"))).toEqual({ 仓库: "杭州" });
  expect(change(b, "货值档", "")).toEqual(a);
  expect(filters(b)).toEqual({ 仓库: "上海", 货值档: "普通" });
});
it("双向筛选只改对应条件，联动路径独立于数值键的顺序", () => {
  const path = [
    { field: "20", value: "上海" },
    { field: "10", value: "普通" },
  ];
  const next = change(path, "20", "杭州", "mutual");
  expect(filters(next)).toEqual({ "20": "杭州", "10": "普通" });
  expect(cascade("mutual", next).order).toEqual(["20", "10"]);
  expect(change(path, "20", "", "mutual")).toEqual([path[1]]);
  expect(change(path, "日期", "五月", "mutual")).toHaveLength(3);
  expect(path[0].value).toBe("上海");
  expect(options(["A组", "B组", "上海"], "a", "上海")).toEqual(["A组", "上海"]);
});
it("先按状态和历史标题筛选，再合并同系列", () => {
  const first: Entry = {
    id: "1",
    series: "a",
    title: "库存",
    version: 1,
    revision: 1,
    time: "2026",
    state: "已共享",
    size: 2,
    owned: true,
    latest: false,
    active: true,
    reviewable: false,
  };
  const second = {
    ...first,
    title: "盘点",
    id: "2",
    revision: 2,
    latest: true,
    state: "私有",
  };
  expect(shelf([first, second], "", "all")).toEqual([second]);
  expect(shelf([first, second], "库存", "all")).toEqual([first]);
  expect(shelf([first, second], "", "shared")).toEqual([first]);
});
it("保存只传引用和配置，不传本地计算结果或查询条件", () => {
  const t: Turn = {
    id: "1",
    parent: null,
    time: "2026",
    intent: {
      query: { op: "sum", group: "", measure: "金额", condition: null },
      filters: [{ field: "仓库", value: "上海" }],
    },
  };
  const widget = tile(t, "line");
  expect(widget.chart).toBe("card");
  const command = payload({ title: " 盘点 ", widgets: [widget] });
  expect(command.title).toBe("盘点");
  expect(JSON.stringify(command)).not.toContain("上海");
  expect(command.widgets[0].turn).toBe("1");
  expect(command).not.toHaveProperty("upgrade");
});
it("升级须显式指定基版且只发送组件引用", () => {
  const draft = { title: "盘点", widgets: [], upgrade: true };
  expect(payload(draft)).not.toHaveProperty("upgrade");
  expect(payload({ ...draft, base: "sheet1" })).toEqual({
    ...draft,
    base: "sheet1",
  });
});
