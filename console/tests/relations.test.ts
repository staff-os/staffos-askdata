import {
  applyPlan,
  revisionPlan,
  binding,
  transferKey,
} from "../src/revisions";
import type { Head } from "../src/datasets";
import { expect, it } from "vitest";
import {
  blankNode,
  graphLinks,
  openGraph,
  orderTree,
  removeSet,
  status,
  without,
} from "../src/relations";
import { availableFields, type Spec } from "../src/datasets";
const source = (id: string) => ({
  id,
  name: id,
  revision: 1,
  ref: "sales-pg",
  object: "test",
  paused: false,
  intervalMinutes: 0,
});
const node = (id: string, parent = 0) => {
  const n = blankNode();
  n.parent = parent;
  n.side.ref.source = id;
  n.side.ref.dedicated = true;
  n.side.ref.revision = 1;
  n.side.columns = ["id", "version", "name"].map((name) => ({
    name,
    description: "",
    type: "text",
    primary: false,
  }));
  n.pairs = [{ left: "id", right: "id" }];
  return n;
};
it("删除分支仅移除它的下游，保留其他来源的同名列", () => {
  const nodes = [node("m"), node("a"), node("b"), node("c", 1), node("d", 2)];
  expect(orderTree(nodes).map((t) => t.index)).toEqual([0, 1, 3, 2, 4]);
  const all = availableFields(
    nodes[0].side,
    nodes.slice(1).map((n) => n.side),
    [],
  );
  all.find((f) => f.source === "a" && f.column === "name")!.label = "仓库";
  all.find((f) => f.source === "b" && f.column === "name")!.label = "品牌";
  const keep = without(nodes, removeSet(nodes, 1));
  expect(graphLinks(keep).map((l) => [l.parent, l.table.source])).toEqual([
    ["m", "b"],
    ["b", "d"],
  ]);
  expect(
    availableFields(
      keep[0].side,
      keep.slice(1).map((n) => n.side),
      all,
    )
      .filter((f) => f.column === "name")
      .map((f) => f.label),
  ).toEqual(["name", "品牌", "name"]);
});
it("按原来的键和来源重开双表，旧来源版本变化后清空下游关联键", () => {
  const main = node("m"),
    d = node("d");
  const spec: Spec = {
    id: "x",
    name: "旧版",
    version: 1,
    strict: false,
    readers: [],
    main: { ...main.side.ref, key: "warehouse" },
    lookup: { ...d.side.ref, key: "id" },
    fields: [
      { right: true, column: "name", role: "text", op: "sum", label: "仓库" },
    ],
  };
  const opened = openGraph([source("m"), source("d")], spec);
  expect(opened.fields[0].source).toBe("d");
  expect(graphLinks(opened.nodes)[0]).toMatchObject({
    parent: "m",
    strict: false,
    pairs: [{ left: "warehouse", right: "id" }],
  });
  const changed = openGraph(
    [source("m"), { ...source("d"), revision: 2 }],
    spec,
  );
  expect(changed.fields).toHaveLength(0);
  expect(changed.nodes[1].pairs[0].left).toBe("");
});
it("组合键不能重复、缺失或包含租户列", () => {
  const main = node("m"),
    d = node("d");
  const check = () => status([main, d], 1);
  expect(check()).toBe("");
  d.pairs.push({ left: "id", right: "version" });
  expect(check()).toContain("重复");
  d.pairs[1].left = "version";
  expect(check()).toBe("");
  main.side.ref.tenant = "version";
  expect(check()).toContain("关联键");
});

function revisionCase() {
  const m = node("m"),
    d = node("d");
  d.pairs.push({ left: "version", right: "version" });
  const h: Head = {
    id: "set",
    version: 5,
    active: true,
    time: "",
    summary: { rows: 0, matched: 0, groups: 0, blanks: [], totals: [] },
    spec: {
      id: "set",
      version: 4,
      name: "组合关联",
      main: m.side.ref,
      lookup: null,
      links: graphLinks([m, d]),
      strict: true,
      readers: [],
      fields: [
        {
          source: "m",
          column: "name",
          label: "商品",
          role: "input",
          op: "sum",
          right: false,
        },
        {
          source: "d",
          column: "name",
          label: "品牌",
          role: "text",
          op: "sum",
          right: true,
        },
      ],
    },
  };
  const sources = [{ ...source("m"), revision: 2 }, source("d")];
  const { nodes, fields } = openGraph(sources, h.spec);
  nodes[0].side.columns = m.side.columns;
  nodes[1].side.columns = d.side.columns;
  const types = { name: "text", version: "text", id: "text" };
  const dir = {
    fields: [],
    sources,
    bindings: [],
    connections: [],
    schemas: {
      set: { version: 5, types: { m: { ...types }, d: { ...types } } },
    },
  };
  return {
    h,
    nodes,
    fields,
    dir,
    plan: () => revisionPlan(h, nodes, fields, dir)!,
  };
}

it("换版先复核隔离范围，再显式带入同名同类型的计算输入与完整组合键", () => {
  const { h, nodes, fields, plan } = revisionCase();
  expect(nodes[0].side.ref.dedicated).toBe(false);
  expect(plan().candidates).toHaveLength(0);
  expect(plan().keys).toHaveLength(0);
  nodes[0].side.ref.dedicated = true;
  const suggestion = plan();
  expect(suggestion.keys).toHaveLength(1);
  expect(suggestion.candidates.map((f) => f.label)).toEqual(["商品"]);
  expect(status(nodes, 1)).toContain("关联键");
  applyPlan(suggestion, fields);
  expect(status(nodes, 1)).toBe("");
  expect(fields.map((f) => [f.label, f.role])).toEqual([
    ["品牌", "text"],
    ["商品", "input"],
  ]);
  expect(binding(h.spec, "m", (s) => s)[1]).toContain(
    "id = id 且 version = version",
  );
  nodes[1].pairs[1].left = "name";
  expect(h.spec.links![0].pairs[1].left).toBe("version");
  expect(plan().keys).toHaveLength(0);
  expect(plan().candidates).toHaveLength(0);
});

it("类型变化、缺少历史记录、租户列、重名与部分已填的键均不自动套用", () => {
  const { nodes, fields, dir, plan } = revisionCase();
  const ref = nodes[0].side.ref;
  ref.dedicated = true;
  dir.schemas.set.version = 4;
  expect(plan().keys).toHaveLength(0);
  expect(plan().candidates).toHaveLength(0);
  dir.schemas.set.version = 5;
  const types = dir.schemas.set.types;
  types.d.version = "int8";
  types.m.name = "int8";
  expect(plan().keys).toHaveLength(0);
  expect(plan().candidates).toHaveLength(0);
  types.d.version = types.m.name = "text";
  ref.tenant = "id";
  expect(plan().keys).toHaveLength(0);
  ref.tenant = "name";
  expect(plan().candidates).toHaveLength(0);
  ref.tenant = "";
  nodes[1].pairs[0].left = "version";
  nodes[0].side.columns.push({ ...nodes[0].side.columns[2] });
  applyPlan(plan(), fields);
  expect(nodes[1].pairs).toEqual([{ left: "version", right: "" }]);
  expect(fields.map((f) => f.label)).toEqual(["品牌"]);
});

it("双表同时替换按原节点定位，关联两端缺一不可，原来源不会写回草稿", () => {
  const { h, nodes, fields, plan } = revisionCase();
  fields.splice(0);
  nodes[0].side.ref.source = "stock";
  nodes[1].side.ref.source = "details";
  nodes[0].side.ref.dedicated = true;
  expect(transferKey(h.spec, nodes)).toBeTruthy();
  expect(plan().transfer).toBe(true);
  nodes[1].side.columns[0].type = "int";
  expect(plan().keys).toHaveLength(0);
  nodes[1].side.columns[0].type = "TEXT";
  applyPlan(plan(), fields);
  expect(status(nodes, 1)).toBe("");
  expect(fields.map((f) => f.source)).toEqual(["stock", "details"]);
  expect(h.spec.main.source).toBe("m");
  expect(h.spec.fields[1].source).toBe("d");
});
