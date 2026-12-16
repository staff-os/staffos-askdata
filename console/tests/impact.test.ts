import { openGraph } from "../src/relations";
import { availableFields } from "../src/datasets";
import { planRepairs, assignColumn } from "../src/repairs";
import { expect, it } from "vitest";
import { impactFor, usageNotice } from "../src/sources/impact";
import type { Head } from "../src/datasets";
import type { Directory } from "../src/sources/model";
const source = (id: string) => ({
  id,
  name: "表" + id,
  ref: "local",
  object: id,
  revision: 1,
  paused: false,
  intervalMinutes: 0,
});
const a = source("a"),
  b = source("b"),
  c = source("c");
const dir: Directory = {
  connections: [],
  bindings: [],
  fields: [],
  sources: [a, b, c],
};
const table = (source: string) => ({
  source,
  revision: 1,
  dedicated: false,
  tenant: "tenant",
  key: "id",
});
const head: Head = {
  id: "test",
  version: 3,
  active: true,
  time: "2026",
  summary: { rows: 1, matched: 1, groups: 1, blanks: [], totals: [] },
  spec: {
    id: "test",
    version: 2,
    name: "库存",
    main: table("a"),
    strict: true,
    readers: [],
    lookup: null,
    links: [
      {
        parent: "a",
        table: table("b"),
        pairs: [
          { left: "sku", right: "id" },
          { left: "org", right: "org" },
        ],
        strict: true,
      },
      {
        parent: "b",
        table: table("c"),
        pairs: [{ left: "zone", right: "id" }],
        strict: false,
      },
    ],
    fields: [
      {
        source: "b",
        right: true,
        column: "zone",
        label: "区域代码",
        role: "input",
        op: "sum",
      },
      {
        source: "c",
        right: true,
        column: "name",
        label: "区域",
        role: "text",
        op: "sum",
      },
    ],
  },
};
const columns = (...names: string[]) =>
  names.map((name) => ({
    name,
    description: "",
    primary: false,
    type: "text",
  }));
it("中间表保留上下游组合键、租户列和计算输入，不混入其他来源的字段", () => {
  const item = impactFor(head, b, dir)!;
  expect(item.rows.map((r) => r.column)).toEqual([
    "tenant",
    "id",
    "org",
    "zone",
  ]);
  expect(item.rows[3].uses.map((u) => u.target)).toEqual([
    "表c · id",
    "区域代码",
  ]);
  expect(item.rows[1].uses[0].target).toBe("表a · sku");
  expect(item.search).not.toContain("name");
  expect(impactFor({ ...head, active: false }, b, dir)).toBeUndefined();
});
it("区分未探查、缺列、重名和换版，列名大小写与服务端一致", () => {
  expect(impactFor(head, c, dir)?.status).toBe("未核对");
  expect(impactFor(head, c, dir, columns("tenant", "id", "name"))?.status).toBe(
    "源列齐全",
  );
  const row = impactFor(
    head,
    { ...c, revision: 2 },
    dir,
    columns("tenant", "id", "id", "Name"),
  )!;
  expect(row.changed).toBe(true);
  expect(row.issues).toBe(2);
  expect(row.rows.map((r) => r.issue)).toEqual(["", "列名重复", "缺少此列"]);
  expect(impactFor(head, b, { ...dir, sources: [b, c] })?.paused).toBe(true);
});
it("旧版双表关系从 right 定位来源，不展示非本人数据集信息", () => {
  const old = {
    ...head,
    spec: {
      ...head.spec,
      links: null,
      lookup: table("c"),
      fields: [{ ...head.spec.fields[1], source: undefined }],
    },
  };
  expect(impactFor(old, c, dir)?.rows.map((r) => r.column)).toEqual([
    "tenant",
    "id",
    "name",
  ]);
  expect(
    usageNotice(
      { ...dir, usage: { c: { restricted: true, stamp: "secret" } } },
      "c",
    ),
  ).not.toContain("secret");
  expect(usageNotice(dir, "a")).toBe("");
});
it("同名列变更长度与发布版本进行对比，未选字段不参与", () => {
  const withTypes = {
    ...dir,
    schemas: {
      test: {
        version: 3,
        types: {
          c: { tenant: "int8", id: "varchar(10)", name: "varchar(20)" },
        },
      },
    },
  };
  const live = columns("tenant", "id", "name", "extra").map((f, i) => ({
    ...f,
    physical: ["int8", "varchar(10)", "varchar(40)", "int4"][i],
  }));
  const info = impactFor(head, c, withTypes, live)!;
  expect(info.rows[2]).toMatchObject({
    issue: "类型变化",
    before: "varchar(20)",
    actual: "varchar(40)",
  });
  expect(info.status).toBe("1 列类型变化");
  expect(info.rows).toHaveLength(3);
  expect(info.unknown).toBe(false);
  expect(impactFor({ ...head, version: 4 }, c, withTypes, live)?.unknown).toBe(
    true,
  );
});
it("自动租户列与关联键分别检查，缺列时仍能看到发布类型", () => {
  const withTypes = {
    ...dir,
    schemas: {
      test: { version: 3, types: { b: { tenant_id: "bigint", id: "int4" } } },
    },
  };
  const info = impactFor(head, b, withTypes, columns("tenant", "org", "zone"))!;
  expect(info.rows.find((r) => r.column === "id")).toMatchObject({
    before: "int4",
    issue: "缺少此列",
  });
  expect(info.rows.find((r) => r.column === "tenant_id")?.uses[0].role).toBe(
    "租户列",
  );
  expect(info.issues).toBe(2);
});

it("缺列修复排除租户、重名、已占用与异表字段，保留计算输入并可撤销", () => {
  const { nodes, fields: old } = openGraph(dir.sources, head.spec);
  nodes[0].side.columns = columns("tenant", "foreign");
  nodes[1].side.columns = columns("tenant", "dupe", "dupe", "new_code", "used");
  nodes[2].side.columns = columns("name");
  const fields = availableFields(
    nodes[0].side,
    nodes.slice(1).map((n) => n.side),
    old,
  );
  const used = fields.find((f) => f.column === "used")!;
  used.role = "text";
  const list = planRepairs(head, nodes, fields, dir);
  expect(list).toHaveLength(1);
  const r = list[0];
  for (const bad of ["tenant", "dupe", "foreign", "name", "used"]) {
    assignColumn(r, fields, bad);
    expect(r.chosen).toBeUndefined();
  }
  assignColumn(r, fields, "new_code");
  expect(r.chosen).toMatchObject({
    source: "b",
    label: "区域代码",
    role: "input",
    column: "new_code",
  });
  expect(planRepairs(head, nodes, fields, dir)[0].chosen).toBe(r.chosen);
  assignColumn(r, fields, "");
  expect(fields.find((f) => f.column === "new_code")).toMatchObject({
    role: "",
    label: "new_code",
  });
  expect(used.role).toBe("text");
  assignColumn(r, fields, null);
  expect(r.removed).toBe(true);
});
