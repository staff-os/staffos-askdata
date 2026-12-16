import { expect, it } from "vitest";
import { matchObjects, namesInUse } from "../src/sources/batch";
it("限定模式检索表名、过滤已接入对象，保持原目录不变", () => {
  const objects = ["sales", "sales_header", "Orders", "constructor"];
  const used = new Map([["sales", "已接入"]]);
  expect(matchObjects(objects, "public", "PUBLIC.Sales", used, true)).toEqual([
    "sales_header",
  ]);
  expect(matchObjects(objects, "public", " orders ", used, false)).toEqual([
    "Orders",
  ]);
  expect(matchObjects(objects, "public", "", used, true)).toEqual(
    objects.slice(1),
  );
  expect(objects).toHaveLength(4);
});
it("同时标出批内同名和已保存重名，名称可修改", () => {
  const items = [" 同库 ", "同库", " SALES", " ", "库存"].map((name, i) => ({
    name,
    object: String(i),
  }));
  expect(namesInUse(items, ["sales"])).toEqual([
    "本批名称重复",
    "本批名称重复",
    "已有同名连接",
    "填写连接名称",
    "",
  ]);
  items[0].name = "另一个名称";
  expect(namesInUse(items, []).slice(0, 2)).toEqual(["", ""]);
});
