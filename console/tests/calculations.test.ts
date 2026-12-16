import { it, expect } from "vitest";
import {
  projected,
  validateFields,
  spliceFormula,
  references,
  trialRows,
  type Calculation,
} from "../src/calculations";
import type { Field } from "../src/datasets";
const fields: Field[] = [
  { column: "units", label: "数量", role: "number", op: "sum", right: false },
  { column: "price", label: "单价", role: "input", op: "sum", right: false },
];
const amount: Calculation = {
  label: "金额",
  role: "number",
  op: "sum",
  formula: "[数量]*NUMBER([单价])",
  description: "",
};
it("辅助列不展示，试算数值与空值对应正确的输出列", () => {
  const calcs = [
    amount,
    {
      ...amount,
      label: "分档",
      role: "text",
      formula: "IF([金额]>40,'高','低')",
    },
  ];
  expect(projected(fields, calcs).map((f) => f.label)).toEqual([
    "数量",
    "金额",
    "分档",
  ]);
  const stat = { sum: "100", count: 3, max: "80", min: "2" };
  const view = trialRows(fields, calcs, {
    rows: 3,
    groups: 2,
    matched: 3,
    blanks: [0, 1, 2],
    totals: [stat, { ...stat, sum: "110" }],
  });
  expect(view[0].total?.sum).toBe("110");
  expect(view[1].blanks).toBe(2);
  expect(validateFields(fields, [{ ...amount, label: "数量" }])).toContain(
    "重复",
  );
  expect(validateFields([fields[1]], [])).toContain("不会发布");
});
it("按光标或选区插入字段、函数，跳过文本内的伪引用", () => {
  expect(spliceFormula("20*", 3, 3, "[数量]")).toEqual({
    formula: "20*[数量]",
    cursor: 7,
  });
  expect(spliceFormula("[数量]*2", 0, 4, "ROUND(, 2)", true).formula).toBe(
    "ROUND([数量], 2)*2",
  );
  expect(spliceFormula("", 0, 0, "IF(, '是', '否')", true).cursor).toBe(3);
  expect(references("CONCAT('[数量]',[单价])", "数量")).toBe(false);
  expect(references("[数量]+1", "数量")).toBe(true);
});
