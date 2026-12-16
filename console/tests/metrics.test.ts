import { it, expect } from "vitest";
import {
  axes,
  start,
  percentage,
  downstream,
  common,
  type Entry,
} from "../src/metrics/model";
const ratio: Entry = {
  id: "1",
  rule: { ...start(true), dimensions: ["region", "channel"] },
  version: 1,
  state: "已发布",
};
const linked: Entry = {
  id: "2",
  rule: {
    ...start(),
    key: "child",
    left: "refund_ratio",
    dimensions: ["month", "channel"],
  },
  dependencies: [ratio],
  version: 1,
  state: "已发布",
};
it("共同维度由冻结的依赖决定", () => {
  expect(axes(linked)).toEqual(["channel"]);
  expect(common([ratio, linked])).toEqual(["channel"]);
});
it("百分比由被引用的比例指标传递", () => {
  expect(percentage(linked)).toBe(true);
  expect(downstream("refund", [linked])).toEqual([linked]);
});
it("空白指标不带入教学样例", () => {
  expect(start().key).toBe("");
  expect(start(true).key).toBe("refund_ratio");
});
