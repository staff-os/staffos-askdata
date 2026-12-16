import { expect, it } from "vitest";
import { money, growth, amount } from "../src/format";
it("空值与零分开显示", () => {
  expect(money(null)).toBe("—");
  expect(money(0)).toBe("0 元");
});
it("万元保留到分", () => {
  expect(amount(80000000)).toBe("80 万元");
  expect(amount(1)).toBe("0.000001 万元");
});
it("负值和零基数", () => {
  expect(growth(-20)).toBe("-20%");
  expect(growth(null)).toBe("不可比");
});
