import { expect, it } from "vitest";
import { LinkHistory, representatives, type Board } from "../src/boards";
const first: Board = {
  series: "a",
  id: "1",
  title: "经营",
  owned: true,
  revision: 1,
  shared: true,
  state: "已共享",
  size: 1,
  layout: "side",
  chart: "bar",
  reviewable: false,
  latest: false,
};
const update = {
  ...first,
  id: "2",
  title: "销售",
  revision: 2,
  shared: false,
  latest: true,
  state: "私有",
};
const other = {
  ...first,
  id: "3",
  owned: false,
  shared: false,
  reviewable: true,
  series: "b",
  state: "待复核",
};
const rows = [first, other, update];
it("同名作品独立，按版本号取最新", () => {
  expect(representatives(rows, "all", "")).toEqual([update, other]);
});
it("匹配旧标题和共享状态只显示命中版本", () => {
  expect(representatives(rows, "shared", "")).toEqual([first]);
  expect(representatives(rows, "mine", " 经营 ")).toEqual([first]);
});
it("复核人与作者视图互不混入", () => {
  expect(representatives(rows, "review", "")).toEqual([other]);
  expect(representatives(rows, "mine", "")).toEqual([update]);
});

it("从渠道开始，逐级回退和清除后仍能恢复，改选会中断重做", () => {
  const path = new LinkHistory();
  path.apply("", "线下");
  path.apply("华北", "线下");
  expect(path.current.channelFirst).toBe(true);
  path.apply("", "");
  expect(path.move(-1)).toBe(true);
  expect(path.current.region).toBe("华北");
  expect(path.move(1)).toBe(true);
  path.move(-1);
  path.apply("华东", "线下");
  expect(path.canRedo).toBe(false);
  path.apply("华东", "");
  path.apply("华东", "线上");
  expect(path.current.channelFirst).toBe(false);
  path.reset();
  expect(path.canUndo || path.canRedo).toBe(false);
  expect(path.current.channel).toBe("");
});
it("交叉分组一次生效，最近二十次修改可撤销", () => {
  const path = new LinkHistory();
  path.apply("华东", "线上");
  path.apply("华东", "线上");
  expect(path.current.channelFirst).toBe(false);
  expect(path.index).toBe(1);
  for (let i = 0; i < 25; i++) path.apply(String(i), "");
  expect(path.index).toBe(20);
  for (let i = 0; i < 20; i++) expect(path.move(-1)).toBe(true);
  expect(path.move(-1)).toBe(false);
  expect(path.current.region).toBe("4");
});
