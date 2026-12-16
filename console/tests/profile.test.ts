import { expect, it } from "vitest";
import { readTextFile, decode } from "../src/sources/delimited";
import { completeness, matches } from "../src/sources/profile";
it("空表与近乎完整的字段不显示为完整", () => {
  expect(completeness(0, 0)).toBe("—");
  expect(completeness(10000, 1)).toBe("<100%");
  expect(completeness(10000, 9999)).toBe("<0.1%");
  expect(completeness(3, 1)).toBe("66.7%");
  expect(completeness(3, 0)).toBe("100%");
});
it("关键字可与缺失和重复筛选组合", () => {
  const field = {
    name: "Shop",
    type: "text",
    primary: false,
    nulls: 1,
    blanks: 0,
    counts: {
      missing: 1,
      extra: 2,
      distinct: 2,
      singletons: 1,
      duplicateGroups: 1,
      candidate: false,
    },
  };
  expect(matches(field, " sho ", "重复")).toBe(true);
  expect(matches(field, "shop", "缺失")).toBe(true);
  expect(matches(field, "code", "重复")).toBe(false);
  expect(matches(field, "", "候选")).toBe(false);
});
it("CSV 拒绝空文件、超限和错误编码", async () => {
  const bad = {
    size: 1,
    name: "t.csv",
    arrayBuffer: async () => Uint8Array.from([255]).buffer,
  };
  const parsed = await readTextFile(bad as File);
  expect(() => decode(parsed.bytes, parsed.encoding)).toThrow("UTF-8");
  for (const size of [0, 2000001])
    await expect(readTextFile({ size, name: "t.csv" } as File)).rejects.toThrow(
      "2 MB",
    );
});
