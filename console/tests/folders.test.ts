import { it, expect } from "vitest";
import { directory, all, selectPage } from "../src/sources/folders";
import type { Source } from "../src/sources/model";
it("目录路径区分不同上级的同名子目录，父级计数含下级", () => {
  const view = directory(
    {
      version: 1,
      items: [
        { id: "w", parent: "", name: "华西" },
        { id: "s", parent: "w", name: "仓储" },
        { id: "e", parent: "", name: "华东" },
        { id: "t", parent: "e", name: "仓储" },
      ],
      assigned: { one: "s", two: "w", three: "t" },
    },
    ["one", "two", "three", "four"].map((id) => ({ id }) as Source),
  );
  expect(view.title("t")).toBe("华东 / 仓储");
  expect(view.contains("e", "t")).toBe(true);
  expect(view.contains("e", "s")).toBe(false);
  expect(view.contains("", "s")).toBe(false);
  expect(view.contains(all, "")).toBe(true);
  expect(view.options.map((o) => [o.id, o.count])).toEqual([
    [all, 4],
    ["", 1],
    ["e", 1],
    ["t", 1],
    ["w", 2],
    ["s", 1],
  ]);
});
it("跨页只增减本页，重复点击不重复计数，限制一百条", () => {
  expect(selectPage(["1", "2"], ["2", "3"], true)).toEqual(["1", "2", "3"]);
  expect(selectPage(["1", "2"], ["2", "3"], false)).toEqual(["1"]);
  expect(
    selectPage(
      Array.from({ length: 99 }, (_, i) => String(i)),
      ["x", "y"],
      true,
    ),
  ).toHaveLength(100);
});
