import { it, expect } from "vitest";
import {
  byOwner,
  propertyText,
  ownerName,
  type Properties,
} from "../src/sources/properties";

const card: Properties = {
  token: "one",
  assigned: true,
  mine: false,
  updated: "",
  description: "入库记账",
  owner: { name: "周林", account: "zhou", organization: "仓储", id: "71" },
};
it("未建属性的旧连接归入未分配", () => {
  expect(byOwner(undefined, "vacant")).toBe(true);
  expect(byOwner(undefined, "mine")).toBe(false);
  expect(byOwner(card, "assigned")).toBe(true);
  expect(byOwner({ ...card, mine: true }, "mine")).toBe(true);
  expect(byOwner({ ...card, mine: true }, "vacant")).toBe(false);
});
it("关键词只覆盖已经可见的信息", () => {
  expect(propertyText(card)).toContain("周林 · zhou");
  expect(propertyText(card)).toContain("入库记账");
  expect(ownerName({ ...card, mine: true })).toBe("我负责");
  const hidden = { ...card, owner: null };
  expect(propertyText(hidden)).not.toContain("zhou");
  expect(ownerName(hidden)).toBe("已分配");
});
