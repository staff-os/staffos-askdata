import { it, expect } from "vitest";
it("成员变更区分脱敏解除、隐藏、无权访问及指标术语增减", () => {
  const before = {
    source: "仅主组织",
    reasons: [],
    enabled: true,
    rows: 2,
    masked: ["仓库"],
    hidden: [],
    metrics: ["货值"],
    terms: [],
  };
  const after = {
    ...before,
    masked: [],
    hidden: ["金额"],
    metrics: [],
    terms: ["库房"],
  };
  const changes = memberChanges({ before, after }, ["仓库", "金额", "档位"]);
  expect(changes.fields).toEqual([
    { name: "仓库", from: "脱敏", to: "可见" },
    { name: "金额", from: "可见", to: "隐藏" },
  ]);
  expect(changes.definitions).toEqual([
    { title: "指标收回", items: ["货值"] },
    { title: "术语新增", items: ["库房"] },
  ]);
  expect(
    memberChanges({ before, after: { ...after, enabled: false } }, ["仓库"])
      .fields[0].to,
  ).toBe("不可访问");
});
import {
  memberChanges,
  missingDependencies,
  indicatorSummary,
  fieldEffect,
  verdict,
  rowSummary,
  validRows,
  type Impact,
  blank,
  people,
  mode,
  status,
  setMode,
  describe,
  signature,
  type Directory,
} from "../src/governance/scopes";
import type { Choice } from "../src/datasets";
it("旧规则保留全部行，组合授权明确且或关系和空组风险", () => {
  const rule = blank();
  expect(rowSummary(rule)).toBe("全部行");
  expect(validRows(rule)).toBe(true);
  rule.alternatives = [[]];
  expect(validRows(rule)).toBe(false);
  rule.rows = [
    { field: "仓库", values: ["上海"] },
    { field: "档位", values: ["重点"] },
  ];
  rule.alternatives = [[{ field: "仓库", values: ["杭州"] }]];
  expect(validRows(rule)).toBe(true);
  expect(describe(rule)).toContain(
    "（仓库 ∈ 上海 且 档位 ∈ 重点） 或 （仓库 ∈ 杭州）",
  );
  rule.alternatives[0][0].values = [];
  expect(rowSummary(rule)).toContain("待选值");
  expect(validRows(rule)).toBe(false);
});
it("区分全部、空选、指定指标和锁定依赖", () => {
  const rule = blank();
  expect(indicatorSummary(rule)).toContain("含新增");
  rule.indicatorScope = { all: false, codes: [] };
  expect(describe(rule)).toContain("禁用全部指标");
  const item = {
    code: "price",
    name: "单价",
    version: 2,
    dependencies: ["total", "qty"],
  };
  const options = [
    item,
    { code: "total", name: "总额", version: 1, dependencies: [] },
  ];
  const chosen = ["price", "qty"];
  rule.indicatorScope.codes = chosen;
  expect(missingDependencies(item, chosen, options)).toEqual(["总额"]);
  expect(indicatorSummary(rule, options)).toBe("仅限 单价、qty");
  expect(describe(rule)).toContain("price、qty");
});
it("能区分无权限、空结果与依赖隐藏", () => {
  const r = blank();
  r.hidden = ["金额"];
  const report = {
    personal: r,
    organization: null,
    before: { decision: { ...r, hidden: ["金额", "分档"], rows: 0 } },
  } as Impact;
  expect(fieldEffect(report, "金额")).toBe("隐藏");
  expect(fieldEffect(report, "分档")).toBe("依赖隐藏");
  expect(verdict(report.before.decision)).toContain("暂无可见行");
  report.before.decision.enabled = false;
  expect(verdict(report.before.decision)).toBe("拒绝访问");
  expect(fieldEffect(report, "金额")).toBe("不可访问");
});
it("原授权与显式授权合并，保留大编号，停用不回落", () => {
  const id = "910000000000000001",
    r = blank("user-" + id);
  r.enabled = false;
  const w = { state: { rules: [r] }, readers: [id, "4"] } as Directory;
  expect(people(w)).toEqual([r, blank("user-4")]);
  expect(status(r)).toBe("已停用");
  r.enabled = true;
  r.expiresAt = "2025-10-01T00:00:00Z";
  expect(status(r, Date.parse(r.expiresAt))).toBe("已过期");
});
it("字段只能属于一种状态，目录权限变化时旧结果失效", () => {
  const r = blank();
  setMode(r, "仓库", "脱敏");
  expect(mode(r, "仓库")).toBe("脱敏");
  setMode(r, "仓库", "隐藏");
  expect(r.masked).toEqual([]);
  expect(describe(r)).toContain("隐藏 仓库");
  setMode(r, "仓库", "可见");
  expect(mode(r, "仓库")).toBe("可见");
  const c = {
    id: "A",
    version: 1,
    vocabulary: { id: "v" },
    indicators: { id: "m" },
  } as Choice;
  expect(signature(c)).not.toEqual(signature({ ...c, scope: "B" }));
});
