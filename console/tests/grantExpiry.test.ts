import { expect, it } from "vitest";
import {
  ordered,
  phase,
  due,
  change,
  choice,
  type Item,
} from "../src/governance/grantExpiry";
import { blank } from "../src/governance/scopes";
const now = Date.parse("2026-12-01T10:00Z");
function rule(days: number, enabled = true) {
  return {
    ...blank("user-4"),
    enabled,
    expiresAt: new Date(now + days * 86400000).toISOString(),
  };
}
it("七日边界、已过期和已停用互斥，有限期优先", () => {
  const input = [rule(1, false), rule(8), rule(-1), rule(7), blank("user-5")];
  expect(ordered(input, now).map((r) => phase(r, now))).toEqual([
    "7 天内到期",
    "生效中",
    "已过期",
    "长期",
    "已停用",
  ]);
  expect(phase(rule(0), now)).toBe("已过期");
  expect(input[0].enabled).toBe(false);
});
it("仅允许未来时间，统一提交 UTC", () => {
  expect(due("2026-12-01T18:00+08:00", now)).toBeNull();
  expect(due("", now)).toBeNull();
  expect(due("2026-12-02T18:00+08:00", now)).toBe(rule(1).expiresAt);
});
it("保留其他筛选的选择，重复全选不重复计数", () => {
  const arr = choice(["user-1", "user-2"], ["user-1", "org-3"], true);
  expect(arr).toEqual(["user-1", "user-2", "org-3"]);
  expect(choice(arr, ["org-3"], false)).toEqual(["user-1", "user-2"]);
});
it("过期恢复与普通延期分别标记", () => {
  const item = { before: rule(2), after: rule(4), expired: false } as Item;
  expect(change(item)).toBe("延长");
  expect(change({ ...item, after: rule(1) })).toBe("缩短");
  expect(change({ ...item, expired: true })).toBe("恢复授权");
  expect(change({ ...item, after: rule(2) })).toBe("保持原期限");
  expect(change({ ...item, after: rule(1, false) })).toBe("停用");
});
