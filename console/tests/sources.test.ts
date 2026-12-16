import { issue, suggest, restore } from "../src/sources/mapping";
import { expect, it } from "vitest";
import {
  blankEndpoint,
  validEndpoint,
  sameEndpoint,
  mapped,
  diff,
  mappingError,
  period,
  status,
  totals,
  type Runs,
  type Source,
} from "../src/sources/model";
const column = (name: string, type = "int") => ({
  name,
  type,
  primary: false,
  description: "",
});
it("已发布映射被改名时必须重新选择，不静默改用同名列", () => {
  const fields = ["tenant", "cents"];
  expect(
    mapped(fields, [column("tenant"), column("cents")], { cents: "amount" }),
  ).toEqual({ tenant: "tenant", cents: "" });
  expect(
    diff(
      [column("tenant"), column("amount")],
      [column("tenant", "text"), column("cents")],
    ),
  ).toEqual(["tenant 类型从 int 变为 text", "缺少 amount", "新增 cents"]);
});
it("重复字段和未匹配都要阻止下一步", () => {
  const m = { tenant: "a", cents: "a" };
  expect(mappingError("a", m)).toBe("重复使用");
  expect(mappingError("", m)).toBe("未匹配");
  expect(mappingError("a", { ...m, cents: "b" })).toBe("");
});
it("两周时间窗口跨年时按日历计算，允许净额为负", () => {
  expect(period("2026-01-05", -14)).toBe("2025-12-22");
  expect(period("2026-01-05", -1)).toBe("2026-01-04");
  expect(totals({ paid: 0, refund: 1, count: 1 })).toBe(-0.01);
});
it("暂停高于复核失败，失败记录不会误显示为已发布", () => {
  const s: Source = {
    name: "销售",
    id: "1",
    ref: "csv",
    revision: 1,
    paused: false,
    object: "",
    intervalMinutes: 0,
  };
  const runs: Runs = {
    history: [],
    runs: [],
    latest: [{ source_id: "1", status: "FAILED", detail: "", happened: "" }],
  };
  expect(status(s, runs)).toBe("复核失败");
  expect(status({ ...s, paused: true }, runs)).toBe("已暂停");
  expect(status(s)).toBe("已配置");
});

it("数据库端口、地址和沿用密码的边界", () => {
  expect(blankEndpoint("mysql").port).toBe(3306);
  const pg = {
    ...blankEndpoint("postgres"),
    database: "finance",
    host: "10.1.2.3",
    user: "reader",
  };
  expect(pg.port).toBe(5432);
  expect(validEndpoint(pg)).toBe(true);
  expect(validEndpoint({ ...pg, port: 65536 })).toBe(false);
  expect(validEndpoint({ ...pg, host: "https://mydb/" })).toBe(false);
  expect(sameEndpoint(pg, { ...pg })).toBe(true);
  for (const key of Object.keys(pg))
    expect(sameEndpoint(pg, { ...pg, [key]: "other" })).toBe(false);
});

it("建议保留人工选择，不猜单位或重复占用，歧义项由人选择", () => {
  const fields = [
    "流水编号",
    "交易流水号",
    "状态",
    "金额（元）",
    "tenant_id",
    "大区",
  ].map((k) => column(k));
  const { choices, unique } = suggest(
    ["tenant", "cents", "event_id", "state", "region"],
    fields,
    { state: "大区" },
  );
  expect(choices.event_id).toEqual(["流水编号", "交易流水号"]);
  expect(unique).toEqual({ tenant: "tenant_id" });
  expect(issue("cents", { cents: "金额（元）" })).toContain("单位");
  expect(issue("cents", { cents: "交易金额（分）" })).toBe("");
  expect(
    suggest(["cents"], [{ ...column("amount"), description: "金额分" }], {})
      .unique,
  ).toEqual({});
  expect(
    suggest(
      ["tenant", "state"],
      [{ ...column("tenant"), description: "状态" }],
      {},
    ).unique,
  ).toEqual({});
});
it("载入草稿只恢复同名同类型的来源列，部分映射保持留空", () => {
  const draft = {
    source: "A",
    revision: 1,
    token: "x",
    savedAt: "",
    mapping: { day: "日期", region: "地区", state: "交易状态" },
    types: { day: "date", region: "text", state: "text" },
  };
  expect(
    restore(
      ["day", "region", "state", "cents"],
      [column("日期", "text"), column("地区", "text"), column("cents")],
      draft,
    ),
  ).toEqual({
    mapping: { day: "", region: "地区", state: "", cents: "" },
    changed: ["入账日期", "状态"],
  });
});
