import { expect, it } from "vitest";
import {
  importName,
  appendPayload,
  axes,
  blocker,
  inputs,
  type Rule,
} from "../src/append";
import type { Head } from "../src/datasets";
import type { Source } from "../src/sources/model";
const main = {
  source: "m",
  revision: 2,
  tenant: "tenant",
  dedicated: false,
  key: "",
};
const field = {
  column: "day",
  label: "出库日",
  role: "day",
  op: "sum" as const,
  source: "m",
  right: false,
};
const head: Head = {
  id: "d",
  version: 3,
  active: true,
  time: "",
  summary: { rows: 2, matched: 2, groups: 1, blanks: [], totals: [] },
  spec: {
    id: "d",
    name: "出库",
    version: 2,
    main,
    links: [
      {
        parent: "m",
        table: { ...main, source: "s" },
        strict: true,
        pairs: [{ left: "shop", right: "id" }],
      },
    ],
    lookup: null,
    strict: true,
    readers: [],
    fields: [
      field,
      {
        ...field,
        label: "门店",
        column: "name",
        source: "s",
        right: true,
        role: "text",
      },
      { ...field, label: "件数", column: "qty", role: "number" },
      { ...field, label: "计算输入", column: "price", role: "input" },
    ],
  },
};
const sources: Source[] = ["m", "s"].map((id) => ({
  id,
  name: id,
  ref: id === "m" ? "csv" : "sales-my",
  object: "",
  paused: false,
  revision: 2,
  intervalMinutes: 0,
}));
it("防重只选原主表维度，必需列覆盖关联与计算输入", () => {
  expect(axes(head.spec)).toEqual([field]);
  const [a, b] = inputs(head.spec, sources);
  expect(a.columns).toEqual(["tenant", "shop", "day", "qty", "price"]);
  expect(b.columns).toEqual(["tenant", "id", "name"]);
  expect(blocker(head, sources)).toBe("");
  expect(blocker(head, sources.slice(0, 1))).toContain("变更");
  expect(blocker({ ...head, active: false }, sources)).toContain("撤回");
});
it("沿用已发布口径并使用在用版本，从请求中排除文件名", () => {
  const rule: Rule = { keys: ["出库日"], mode: "partition" };
  const result = appendPayload(head, rule, {
    m: { file: "text", name: "secret" },
  });
  expect(result.spec.version).toBe(3);
  expect(result.spec.fields).toBe(head.spec.fields);
  expect(result.files).toEqual({ m: "text" });
  expect(JSON.stringify(result)).not.toContain("secret");
  expect(
    appendPayload({ ...head, spec: { ...head.spec, links: null } }, rule, {
      m: { file: "text", name: "secret" },
    }).file,
  ).toBe("text");
});

it("更正只指定目标版本，沿用当前数据集版本，记录显示替换关系", () => {
  const rule: Rule = { keys: ["出库日"], mode: "partition" };
  const target = {
    version: 2,
    active: true,
    time: "",
    rows: 6,
    editable: true,
    receipt: { rule, rows: 3, partitions: 1 },
  };
  const payload = appendPayload(
    head,
    rule,
    { m: { file: "fixed", name: "secret" } },
    target,
  );
  expect(payload.spec.version).toBe(3);
  expect(payload.replaceVersion).toBe(2);
  expect(importName(target)).toBe("追加 3 行");
  expect(
    importName({
      ...target,
      version: 4,
      receipt: {
        rule,
        rows: 2,
        partitions: 1,
        correction: { version: 2, rows: 3, firstTotal: "13" },
      },
    }),
  ).toBe("更正 v2 · 2 行");
  for (const kind of ["remove", "restore"] as const) {
    expect(
      importName({
        ...target,
        receipt: { ...target.receipt, action: { kind, version: 4 } },
      }),
    ).toBe((kind === "remove" ? "移除" : "恢复") + " v4 · 3 行");
  }
  expect(importName({ ...target, active: false })).toBe("已撤回");
});
