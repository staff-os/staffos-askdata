import { names, mappingError, type Column } from "./model";

export type Choices = Record<string, string>;
export type MappingDraft = {
  source: string;
  revision: number;
  token: string;
  savedAt: string;
  mapping: Choices;
  types: Choices;
};
export const guidance: Choices = {
  tenant: "当前租户的数字编号",
  event_id: "非负整数，逐行唯一",
  day: "按 YYYY-MM-DD 记录",
  region: "例如华东、华北",
  channel: "线上或线下",
  kind: "收或退",
  cents: "整数分，不支持直接使用元",
  state: "仅成功流水",
};
const terms: Record<string, string[]> = {
  tenant: ["tenant_id", "租户编号", "租户ID"],
  event_id: ["流水号", "交易流水号", "交易流水编号", "transaction_id"],
  day: ["交易日期", "记账日期", "event_date"],
  region: ["所属区域", "销售区域", "大区"],
  channel: ["销售渠道", "支付渠道"],
  kind: ["交易类型", "收退标记"],
  cents: [
    "金额分",
    "交易金额（分）",
    "实收金额（分）",
    "amount_cents",
    "amount_in_cents",
  ],
  state: ["交易状态", "流水状态", "status"],
};
const normalized = (name: string) =>
  name.toLowerCase().replace(/[\s_（）()-]/g, "");
const yuan = (name: string) =>
  /(?:[(（]元[)）]|_yuan|金额元|^元|^yuan)$/i.test(name.trim());
export function issue(key: string, selection: Choices) {
  const value = selection[key];
  return (
    mappingError(value, selection) ||
    (key === "cents" && yuan(value) ? "金额单位为元" : "")
  );
}
export function suggest(keys: string[], fields: Column[], selected: Choices) {
  const used = new Set(Object.values(selected));
  const choices: Record<string, string[]> = {};
  const shared = new Map<string, number>();
  for (const key of keys) {
    const accepted = new Set(
      [key, names[key], ...(terms[key] || [])].map(normalized),
    );
    const matches = selected[key]
      ? []
      : fields
          .filter(
            (c) =>
              !used.has(c.name) &&
              !(key === "cents" && yuan(c.name)) &&
              (accepted.has(normalized(c.name)) ||
                (key !== "cents" &&
                  !!c.description &&
                  accepted.has(normalized(c.description)))),
          )
          .map((c) => c.name);
    choices[key] = matches;
    for (const name of matches) shared.set(name, (shared.get(name) || 0) + 1);
  }
  const unique: Choices = {};
  for (const [key, options] of Object.entries(choices))
    if (options.length === 1 && shared.get(options[0]) === 1)
      unique[key] = options[0];
  return { choices, unique };
}
export function restore(
  keys: string[],
  columns: Column[],
  draft: MappingDraft,
) {
  const mapping: Choices = {},
    changed: string[] = [];
  for (const key of keys) {
    const name = draft.mapping[key];
    const valid = columns.some(
      (c) => c.name === name && c.type === draft.types[key],
    );
    if (name && !valid) changed.push(names[key]);
    mapping[key] = valid ? name : "";
  }
  return { mapping, changed };
}
