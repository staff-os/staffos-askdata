import {
  fieldCheck,
  type Field,
  type ModelField,
  type Summary,
} from "./datasets";
export type Calculation = ModelField & { formula: string; description: string };
export const functions = [
  ["ROUND", "ROUND(, 2)", "数值四舍五入，保留 0–8 位小数"],
  ["NUMBER", "NUMBER()", "将文本转为十进制数值"],
  ["IF", "IF(, '是', '否')", "按条件返回两个同类型结果之一"],
  ["COALESCE", "COALESCE(, 0)", "遇空值时改用第二个参数"],
  ["ISBLANK", "ISBLANK()", "判断空值，通常与 IF 一起用"],
  ["ABS", "ABS()", "取数值的绝对值"],
  ["REPLACE", "REPLACE(, '元', '')", "替换文本，如去掉金额单位"],
  ["TRIM", "TRIM()", "去掉文本首尾空白"],
  ["UPPER", "UPPER()", "英文字母转为大写"],
  ["LOWER", "LOWER()", "英文字母转为小写"],
  ["CONCAT", "CONCAT(, '')", "拼接两段文本"],
  ["MONTH", "MONTH()", "从日历日期提取年月"],
  ["YEAR", "YEAR()", "从日历日期提取年份"],
] as const;
export function projected(
  fields: Field[],
  calculations: Calculation[],
): Field[] {
  return [
    ...fields.filter((f) => f.role !== "input"),
    ...calculations.map((f) => ({ ...f, right: false, column: "计算字段" })),
  ];
}
export function validateFields(fields: Field[], calculations: Calculation[]) {
  if (!fields.length) return "请先在来源字段中启用列";
  const issue = fieldCheck([...fields, ...calculations]);
  if (issue) return issue;
  if (!projected(fields, calculations).length)
    return "仅用于计算的列不会发布，请创建计算字段";
  if (calculations.length > 12) return "最多创建 12 个计算字段";
  if (calculations.some((f) => !f.formula.trim())) return "请补全表达式";
  return "";
}
export function spliceFormula(
  text: string,
  start: number,
  end: number,
  token: string,
  fn = false,
) {
  const selected = text.slice(start, end);
  const insertion = fn ? token.replace("(", "(" + selected) : token;
  const cursor =
    start + (fn && !selected ? token.indexOf("(") + 1 : insertion.length);
  return {
    formula: text.slice(0, start) + insertion + text.slice(end),
    cursor,
  };
}
export function references(text: string, name: string) {
  return text.replace(/'(?:''|[^'])*'/g, "").includes("[" + name + "]");
}
export function trialRows(
  fields: Field[],
  calcs: Calculation[],
  summary: Summary,
) {
  const published = projected(fields, []);
  let measure = published.filter((f) => f.role === "number").length;
  return calcs.map((c, i) => ({
    label: c.label,
    blanks: summary.blanks[published.length + i],
    total: c.role === "number" ? summary.totals[measure++] : undefined,
  }));
}
