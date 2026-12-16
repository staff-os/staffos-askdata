import { expect, it } from "vitest";
import {
  starter,
  state,
  facts,
  changes,
  label,
  localTime,
} from "../src/governance/policy";
it("停用优先且到期当刻不再生效", () => {
  const p = { ...starter(), expiresAt: "2026-01-01T00:00:00Z" };
  expect(state(p, Date.parse(p.expiresAt))).toBe("已过期");
  expect(state({ ...p, enabled: false })).toBe("已停用");
  expect(new Date(localTime(p.expiresAt)).getTime()).toBe(
    Date.parse(p.expiresAt),
  );
});
it("业务域空交集与无限制需要区分", () => {
  expect(facts(starter()).业务域).toBe("全部业务域");
  expect(changes(starter(), { ...starter(), domains: [] })).toEqual([
    { label: "业务域", from: "全部业务域", to: "不含自定义口径" },
  ]);
});
it("显示大编号不丢失尾数", () =>
  expect(label("org-9007199254740993")).toBe("组织 9007199254740993"));
