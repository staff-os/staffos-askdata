import { it, expect, vi } from "vitest";
import {
  diagnosticRows,
  mergeResult,
  diagnose,
  type Diagnostic,
} from "../src/sources/diagnosis";
import { type Directory } from "../src/sources/model";
import { api } from "../src/api";
vi.mock("../src/api", () => ({ api: vi.fn() }));
const result: Diagnostic = {
  source: "pg",
  revision: 2,
  code: "AUTH",
  columns: 0,
  elapsedMs: 63,
  checkedAt: "2026-12-16T00:00:00Z",
};
function fixture(): Directory {
  return {
    fields: [],
    bindings: [],
    connections: [
      {
        engine: "postgres",
        ref: "pg",
        schema: "public",
        objects: ["sales_view"],
      },
    ],
    sources: ["pg", "old", "paused", "csv"].map((id) => ({
      id,
      ref: id,
      revision: 2,
      name: id + "主库",
      paused: id === "paused",
      object: "sales_view",
      intervalMinutes: 0,
    })),
    diagnostics: [
      result,
      { ...result, source: "old", revision: 1 },
      { ...result, source: "paused" },
    ],
  };
}
it("保留失效引用、过滤文件、隐藏旧版本与暂停结果", () => {
  const rows = diagnosticRows(fixture());
  expect(rows.map((r) => r.status)).toEqual(["异常", "未检查", "已暂停"]);
  expect(rows[0].text).toContain("public.sales_view");
  expect(rows[1].last).toBeUndefined();
});
it("重测仅替换相同修订的本条结果", () => {
  const dir = fixture();
  mergeResult(dir, { ...result, code: "OK", columns: 8 });
  mergeResult(dir, { ...result, revision: 1 });
  expect(dir.diagnostics).toHaveLength(3);
  expect(diagnosticRows(dir)[0].status).toBe("正常");
});
it("请求不传地址、库名和表名", () => {
  diagnose(fixture().sources[0]);
  expect(api).toHaveBeenCalledWith("sources/test?diagnose=true", {
    id: "pg",
    revision: 2,
  });
});
