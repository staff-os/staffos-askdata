export type Source = {
  id: string;
  name: string;
  ref: string;
  object: string;
  paused: boolean;
  intervalMinutes: number;
  revision: number;
};
export type Column = {
  physical?: string;
  name: string;
  type: string;
  primary: boolean;
  description: string;
};
export type Endpoint = {
  engine: string;
  host: string;
  port: number;
  database: string;
  schema: string;
  user: string;
};
export function blankEndpoint(engine: string): Endpoint {
  return {
    engine,
    host: "",
    port: engine === "mysql" ? 3306 : 5432,
    database: "",
    schema: engine === "postgres" ? "public" : "",
    user: "",
  };
}
export function sameEndpoint(a: Endpoint, b?: Endpoint) {
  return (
    !!b &&
    a.engine === b.engine &&
    a.host === b.host &&
    a.port === b.port &&
    a.database === b.database &&
    a.schema === b.schema &&
    a.user === b.user
  );
}
export function validEndpoint(e: Endpoint) {
  return (
    ["postgres", "mysql"].includes(e.engine) &&
    /^[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}$/.test(e.host) &&
    !e.host.includes("..") &&
    Number.isInteger(e.port) &&
    e.port > 0 &&
    e.port <= 65535 &&
    !!e.database &&
    !!e.schema &&
    !!e.user
  );
}
export type Directory = {
  properties?: Record<string, import("./properties").Properties>;
  contactSearch?: boolean;
  diagnostics?: import("./diagnosis").Diagnostic[];
  readerSelection?: boolean;
  schemas?: Record<
    string,
    { version: number; types: Record<string, Record<string, string>> }
  >;
  usage?: Record<string, { restricted: boolean; stamp: string }>;
  datasets?: import("../datasets").Head[];
  mappingDrafts?: import("./mapping").MappingDraft[];
  connections: {
    ref: string;
    engine: string;
    schema: string;
    objects: string[];
    endpoint?: Endpoint;
  }[];
  folders?: import("./folders").Folders;
  sources: Source[];
  bindings: {
    source: string;
    columns: Column[];
    mapping: Record<string, string>;
  }[];
  fields: string[];
};
export type Counts = { count: number; paid: number; refund: number };
export type Control = { end: string; previous: Counts; current: Counts };
export type Version = {
  id: string;
  source: string;
  batch: string;
  digest: string;
  control: Control;
};
export type Entry = {
  source_id: string;
  status: string;
  detail: string;
  happened: string;
};
export type Runs = {
  runs: Entry[];
  active?: Version;
  history: Version[];
  pending?: Version[];
  latest?: Entry[];
  states?: Entry[];
  upcoming?: Record<string, string>;
};
export const engines = {
  postgres: "PostgreSQL",
  mysql: "MySQL",
  csv: "CSV 文件",
};
export type Engine = keyof typeof engines;
export const names: Record<string, string> = {
  tenant: "租户",
  event_id: "流水编号",
  day: "入账日期",
  region: "区域",
  channel: "渠道",
  kind: "收退类型",
  cents: "金额（分）",
  state: "状态",
};
export const events: Record<string, string> = {
  CREATED: "新建连接",
  EDITED: "修改配置",
  PROPERTIES: "更新属性",
  CREDENTIALS: "更新凭据",
  PAUSED: "暂停连接",
  RESUMED: "恢复连接",
  READY: "对账通过",
  VERIFIED: "定时复核通过",
  PUBLISHED: "发布成功",
  FAILED: "复核失败",
  ROLLBACK: "版本回退",
  DELETED: "删除连接",
};
export function time(value?: string) {
  return value
    ? new Date(value).toLocaleString("zh-CN", {
        year: "numeric",
        month: "2-digit",
        day: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
        hour12: false,
      })
    : "—";
}
export function frequency(n: number) {
  return (
    (
      { 0: "手动", 15: "每 15 分钟", 60: "每小时", 1440: "每天" } as Record<
        number,
        string
      >
    )[n] || n + " 分钟"
  );
}
export function engine(s: Source, dir: Directory) {
  return s.ref === "csv"
    ? "csv"
    : dir.connections.find((c) => c.ref === s.ref)?.engine || "unknown";
}
export function typeName(kind: string) {
  return kind === "csv" ? "本地文件" : engines[kind as Engine] || "未登记";
}
export function status(s: Source, runs?: Runs) {
  if (s.paused) return "已暂停";
  if (!runs) return "已配置";
  const last = (runs.states ?? runs.latest)?.find(
    (x) => x.source_id === s.id,
  )?.status;
  if (last === "FAILED") return "复核失败";
  if (runs.pending?.some((item) => item.source === s.id)) return "待发布";
  if (last === "RESUMED" || last === "EDITED") return "待复核";
  return runs.history.some((h) => h.source === s.id) ? "已发布" : "待接入";
}
export function mapped(
  fields: string[],
  cols: Column[],
  previous?: Record<string, string>,
) {
  return Object.fromEntries(
    fields.map((k) => {
      const preferred = previous?.[k] || k;
      return [k, cols.some((c) => c.name === preferred) ? preferred : ""];
    }),
  );
}
export function mappingError(value: string, mapping: Record<string, string>) {
  if (!value) return "未匹配";
  if (Object.values(mapping).filter((x) => x === value).length > 1)
    return "重复使用";
  return "";
}
export function diff(before: Column[] | undefined, after: Column[]) {
  if (!before) return [];
  const changes: string[] = [];
  for (const old of before) {
    const col = after.find((c) => c.name === old.name);
    if (!col) changes.push("缺少 " + old.name);
    else if (col.type !== old.type)
      changes.push(old.name + " 类型从 " + old.type + " 变为 " + col.type);
  }
  for (const c of after)
    if (!before.some((old) => old.name === c.name))
      changes.push("新增 " + c.name);
  return changes;
}
export function totals(c: Counts) {
  return (c.paid - c.refund) / 100;
}
export function period(end: string, offset: number) {
  if (!end) return "";
  const day = new Date(end + "T00:00:00Z");
  day.setUTCDate(day.getUTCDate() + offset);
  return day.toISOString().slice(0, 10);
}
export function actionHint(msg: string) {
  if (/认证|账号/.test(msg)) return "请管理员核对只读账号和凭据引用。";
  if (/超时|无法连接/.test(msg)) return "请检查数据库可用性和网络放行范围。";
  if (/对象|字段|列|表头/.test(msg)) return "请核对来源对象、列名和字段映射。";
  if (/控制数/.test(msg)) return "请逐项核对两周的笔数和金额，金额单位为分。";
  if (/版本|修改|批次/.test(msg))
    return "请关闭编辑页并刷新目录，核对最新版本和批次号。";
  return "请核对输入后重试。";
}
