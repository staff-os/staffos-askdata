import type { Rule, Subject } from "./scopes";

export const windows = [
  "全部规则",
  "7 天内到期",
  "已过期",
  "长期",
  "已停用",
] as const;
export type WindowName = (typeof windows)[number];
export type Operation = "deadline" | "disable";
export type Item = {
  target: Subject;
  expired: boolean;
  matched: number;
  before: Rule;
  after: Rule;
};
export type Review = { stamp: string; changed: number; entries: Item[] };
export const limit = 20;
export function phase(rule: Rule, now: number) {
  if (!rule.enabled) return "已停用";
  if (!rule.expiresAt) return "长期";
  const remaining = Date.parse(rule.expiresAt) - now;
  return remaining <= 0
    ? "已过期"
    : remaining <= 7 * 86400000
      ? "7 天内到期"
      : "生效中";
}
export function ordered(rules: Rule[], now: number) {
  // 有限期的生效规则先处理，其次是过期、长期和停用规则。
  const rank = { "7 天内到期": 0, 生效中: 0, 已过期: 1, 长期: 2, 已停用: 3 };
  return [...rules].sort(
    (a, b) =>
      rank[phase(a, now)] - rank[phase(b, now)] ||
      Date.parse(a.expiresAt || "") - Date.parse(b.expiresAt || "") ||
      a.subject.localeCompare(b.subject),
  );
}
export function change(item: Item) {
  if (!item.after.enabled) return "停用";
  if (item.expired) return "恢复授权";
  if (!item.before.expiresAt) return "设置期限";
  const delta =
    Date.parse(item.after.expiresAt!) - Date.parse(item.before.expiresAt);
  return delta === 0 ? "保持原期限" : delta > 0 ? "延长" : "缩短";
}
export function due(input: string, now: number) {
  const when = Date.parse(input);
  return Number.isFinite(when) && when > now
    ? new Date(when).toISOString()
    : null;
}
export function choice(
  current: string[],
  filtered: string[],
  checked: boolean,
) {
  const keys = new Set(current);
  for (const k of filtered)
    if (checked) keys.add(k);
    else keys.delete(k);
  return [...keys];
}
