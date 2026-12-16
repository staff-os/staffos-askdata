import { expect, it } from "vitest";
import {
  dates,
  stamp,
  initial,
  route,
  validate,
  outcomeText,
  fingerprint,
} from "../src/governance/audit";
it("北京时间跨年、闰日和近七日含今天", () => {
  expect(stamp("2026-12-31T16:00:00Z")).toBe("2027-01-01 00:00:00");
  expect(dates("昨天", Date.parse("2024-03-01T00:00:00Z"))).toEqual({
    start: "2024-02-29",
    end: "2024-02-29",
  });
  expect(dates("近七天", Date.parse("2026-12-31T16:00:00Z"))).toEqual({
    start: "2026-12-26",
    end: "2027-01-01",
  });
  expect(
    validate({ ...initial(), start: "2027-03-01", end: "2027-02-01" }),
  ).toContain("开始");
});
it("超长账号、特殊字符与回看导出保持原检索边界", () => {
  const filter = { ...initial(), actor: "9007199254740993", q: "/ask%&+" };
  expect(validate(filter)).toBe("");
  expect(validate({ ...filter, actor: "12a" })).toContain("编号");
  const read = (u: string) => new URLSearchParams(u.slice(6));
  const p = read(route(filter, "902", "801"));
  expect(p.get("actor")).toBe(filter.actor);
  expect(p.get("q")).toBe(filter.q);
  const context = read(route(filter, "902", "801", "890", true));
  expect(context.get("ceiling")).toBe("902");
  expect(context.get("focus")).toBe("890");
  expect(
    context.has("before") || context.has("q") || context.has("actor"),
  ).toBe(false);
  expect(context.get("export")).toBe("true");
});
it("访问状态区分冲突、未授权、输入有误和未生成指纹", () => {
  expect([200, 401, 403, 409, 422, 500].map(outcomeText)).toEqual([
    "成功",
    "身份未通过",
    "拒绝访问",
    "状态冲突",
    "输入或条件无效",
    "服务异常",
  ]);
  expect(fingerprint("拒绝")).toBe(false);
  expect(fingerprint("f".repeat(64))).toBe(true);
});
