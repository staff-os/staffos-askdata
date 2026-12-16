export interface Policy {
  subject: string;
  enabled: boolean;
  regions: string[];
  metrics: string[];
  channel: boolean;
  minGroup: number;
  domains: string[] | null;
  expiresAt: string | null;
}
export interface PolicyDirectory {
  people: boolean;
  organizations: boolean;
  policies: Policy[];
  heads: Record<string, string>;
  self: string;
  organization: string;
  history: {
    actor: string;
    id: string;
    time: string;
    before: Policy | null;
    after: Policy;
  }[];
}
type Decision = { effective: Policy | null; reason: string };
export interface Simulation {
  subject: import("./scopes").Subject;
  matched: boolean;
  before: Decision;
  after: Decision;
  stamp: string;
  decision: Decision;
}
export const names: Record<string, string> = {
  net: "净销售额",
  paid: "实收金额",
  refund: "退款金额",
};
export function starter(): Policy {
  return {
    subject: "user-",
    enabled: true,
    regions: [],
    metrics: ["net"],
    channel: false,
    minGroup: 0,
    domains: null,
    expiresAt: null,
  };
}
export function label(s: string) {
  return (s.startsWith("user-") ? "个人 " : "组织 ") + s.split("-")[1];
}
export function state(p: Policy, now = Date.now()) {
  return !p.enabled
    ? "已停用"
    : p.expiresAt && Date.parse(p.expiresAt) <= now
      ? "已过期"
      : "生效中";
}
export function facts(p: Policy) {
  return {
    访问状态: p.enabled ? "允许" : "停用",
    区域: p.regions.join("、") || "无",
    基础指标: p.metrics.map((x) => names[x]).join("、") || "无",
    渠道列: p.channel ? "允许分组与筛选" : "禁止访问",
    业务域:
      p.domains === null
        ? "全部业务域"
        : p.domains.join("、") || "不含自定义口径",
    分组门槛: p.minGroup ? "每期至少 " + p.minGroup + " 笔" : "不限制",
    有效期: p.expiresAt
      ? new Date(p.expiresAt).toLocaleString("zh-CN", { hour12: false })
      : "长期",
  };
}
export function changes(before: Policy | null, after: Policy) {
  const current = facts(after),
    prior = before && facts(before);
  return (Object.keys(current) as (keyof typeof current)[])
    .filter((k) => !prior || prior[k] !== current[k])
    .map((k) => ({ label: k, from: prior?.[k], to: current[k] }));
}
export function localTime(s: string | null) {
  if (!s) return "";
  const d = new Date(s);
  return new Date(d.getTime() - d.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, 19);
}
