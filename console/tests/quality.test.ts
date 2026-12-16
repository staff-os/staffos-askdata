import { it, expect } from "vitest";
import {
  qualityDraft,
  qualityError,
  ruleCount,
  ruleText,
} from "../src/quality";
const fields = [
  { label: "日期", role: "day", op: "sum" },
  { label: "仓库", role: "text", op: "sum" },
  { label: "件数", role: "number", op: "sum" },
] as const;
it("规则编辑不改变当前版本，未配置时保持旧请求", () => {
  const q = qualityDraft();
  expect(ruleCount(q)).toBe(0);
  expect(ruleText(q)).toBe("未设置");
  const old = {
    unique: ["仓库", "日期"],
    required: ["件数"],
    window: { field: "日期", from: "2026-12-01", through: "2026-12-31" },
  };
  const next = qualityDraft(old);
  expect(ruleCount(next)).toBe(3);
  expect(qualityError(next, [...fields])).toBe("");
  next.unique.splice(0, 1);
  next.window!.from = "2027-01-01";
  expect(qualityError(next, [...fields])).toContain("不能晚于");
  expect(ruleText(old)).toBe(
    "唯一键 仓库 + 日期 · 必填 件数 · 日期 2026-12-01 至 2026-12-31",
  );
});
it("字段重命名和角色切换后阻止静默取消检查", () => {
  const q = qualityDraft({ unique: ["仓库"], required: ["件数"] });
  expect(qualityError(q, [fields[0]])).toContain("唯一键");
  q.unique = [];
  expect(qualityError(q, [fields[0]])).toContain("必填字段");
  q.window = { field: "日期", from: "2026-12", through: "2027-02" };
  expect(qualityError(q, [...fields])).toContain("完整");
  expect(qualityError(q, [{ ...fields[0], role: "month" }, fields[2]])).toBe(
    "",
  );
  expect(qualityError(q, [fields[2]])).toContain("日期字段");
});
