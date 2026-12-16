import { expect, it } from "vitest";
import { peers, findPeers, selectedItems } from "../src/sources/credentials";
import { blankEndpoint, status, type Directory } from "../src/sources/model";
const endpoint = {
  ...blankEndpoint("postgres"),
  host: "db",
  database: "sales",
  user: "reader",
};
const sources = [
  "a",
  "b",
  "paused",
  "mysql",
  "port",
  "host",
  "db",
  "other",
  "user",
  "csv",
].map((id) => ({
  id,
  name: "销售" + id,
  object: "orders_" + id,
  ref: id,
  revision: 3,
  intervalMinutes: 0,
  paused: id === "paused",
}));
const dir: Directory = {
  sources,
  fields: [],
  bindings: [],
  connections: [
    {},
    {},
    {},
    { engine: "mysql" },
    { port: 5433 },
    { host: "db2" },
    { database: "d2" },
    { schema: "archive" },
    { user: "app" },
  ].map((changes, i) => ({
    ref: sources[i].id,
    engine: "postgres",
    schema: "public",
    objects: [],
    endpoint: { ...endpoint, ...changes },
  })),
};
it("同库同模式同账号才显示，当前连接排第一", () => {
  const list = peers(sources[1], dir);
  expect(list.map((x) => x.id)).toEqual(["b", "a", "paused"]);
  expect(findPeers(list, " Orders_B ")).toEqual([sources[1]]);
  expect(findPeers(list, "销售a")).toEqual([sources[0]]);
  expect(peers(sources[9], dir)).toEqual([]);
});
it("仅提交选中且可用的连接及其版本", () => {
  expect(
    selectedItems(peers(sources[0], dir), [
      "b",
      "b",
      "paused",
      "user",
      "other",
    ]),
  ).toEqual([{ id: "b", revision: 3 }]);
});
it("更新凭据保留上次复核失败状态", () => {
  const entry = { source_id: "a", status: "FAILED", detail: "", happened: "" };
  expect(
    status(sources[0], {
      runs: [],
      history: [],
      latest: [{ ...entry, status: "CREDENTIALS" }],
      states: [entry],
    }),
  ).toBe("复核失败");
});
