import { it, expect } from "vitest";
import { extract, decimal, columnName, serialDate } from "../src/sources/sheet";
const sheet = {
  rows: [
    { number: 1, cells: ["标题"] },
    { number: 2, cells: [" shop ", "memo", "qty"] },
    { number: 3, cells: ["0012", 'A,"B"', "0"] },
    { number: 5, cells: ["0013", "多\n行"] },
    { number: 6, cells: [], problem: "C6 为公式" },
  ],
  merges: [[1, 1] as [number, number]],
};
it("按原始行号裁剪，保留零、引号、空列与换行", () => {
  const r = extract(sheet, 2, 5);
  expect(r.file).toBe('shop,memo,qty\r\n0012,"A,""B""",0\r\n0013,"多\n行",');
  expect([r.count, r.skipped, r.missing]).toEqual([2, 1, 1]);
  expect(r.blanks).toEqual([0, 0, 1]);
});
it("合并标题、汇总公式、空标题、越界和不足一条记录不能通过", () => {
  expect(() => extract(sheet, 1, 5)).toThrow("合并");
  expect(() => extract(sheet, 2, 6)).toThrow("C6");
  expect(() => extract(sheet, 4, 5)).toThrow("为空");
  expect(() => extract(sheet, 2, 7)).toThrow("结束行");
  expect(() => extract(sheet, 2, 2)).toThrow("结束行");
  expect(() => extract(sheet, 2.5, 4)).toThrow("标题行");
});
it("列顺序缺口和超长内容不会被截短", () => {
  const trial = (cells: string[], next: string[]) =>
    extract(
      {
        rows: [
          { number: 1, cells },
          { number: 2, cells: next },
        ],
        merges: [],
      },
      1,
      2,
    );
  expect(() => trial(["a", " a "], ["1", "2"])).toThrow("B1");
  expect(() => trial(["a", "", "c"], ["1"])).toThrow("B1");
  expect(() => trial(["a"], ["1", "2"])).toThrow("超出标题列");
  expect(() => trial(["a"], ["长".repeat(700000)])).toThrow("2 MB");
  expect(columnName(79)).toBe("CB");
});
it("日期系统、虚构闰日和时间", () => {
  expect(serialDate("1", false)).toBe("1900-01-01");
  expect(serialDate("61", false)).toBe("1900-03-01");
  expect(() => serialDate("60", false)).toThrow();
  expect(serialDate("0", true)).toBe("1904-01-01");
  expect(serialDate("39267.5", true)).toBe("2011-07-05 12:00:00");
  expect(serialDate("40729", false)).toBe("2011-07-05");
});
it("科学计数法按字符串展开，不损失精度", () => {
  expect(decimal("1.0000000000000000001E+20")).toBe("100000000000000000010");
  expect(decimal("-1.23e-5")).toBe("-0.0000123");
  expect(decimal("33.5")).toBe("33.5");
  expect(() => decimal("1E+999")).toThrow();
});
