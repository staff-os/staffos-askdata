import { api } from "../api";
import { engine, typeName, type Directory, type Source } from "./model";

export const reasons = {
  OK: ["读取正常", "已通过只读结构检查"],
  AUTH: ["认证失败", "核对只读账号。若已改密，请在连接详情中更新凭据。"],
  NETWORK: ["连接失败", "检查源库服务、网络连通性和端口设置。"],
  OBJECT: ["无权读取或对象不存在", "核对表名和模式，请库管理员检查读取权限。"],
  QUERY: ["查询失败或超时", "检查数据库负载和查询限制，稍后重试。"],
  CONFIG: ["配置异常", "核对数据库、模式、网络授权和站点配置。"],
  REFERENCE: ["引用失效", "请管理员确认引用仍在本站配置且包含此对象。"],
} as const;
export type Diagnostic = {
  source: string;
  revision: number;
  code: keyof typeof reasons;
  columns: number;
  elapsedMs: number;
  checkedAt: string;
};
export const maxBatch = 12;
export const filters = ["全部", "异常", "正常", "未检查", "已暂停"] as const;
export function diagnosticRows(dir: Directory) {
  const history = new Map(dir.diagnostics?.map((v) => [v.source, v]));
  const refs = new Map(dir.connections.map((c) => [c.ref, c]));
  return dir.sources
    .filter((s) => s.ref !== "csv")
    .map((s) => {
      const result = history.get(s.id);
      const last =
        !s.paused && result?.revision === s.revision ? result : undefined;
      const status = s.paused
        ? "已暂停"
        : !last
          ? "未检查"
          : last.code === "OK"
            ? "正常"
            : "异常";
      const ref = refs.get(s.ref);
      const object = [ref?.schema, s.object].filter(Boolean).join(".");
      const kind = engine(s, dir);
      const text = [
        s.name,
        object,
        ref?.endpoint?.host || s.ref,
        typeName(kind),
      ]
        .join(" ")
        .toLowerCase();
      return { s, last, status, text, object, kind };
    });
}
export function diagnose(s: Source) {
  return api<Diagnostic>("sources/test?diagnose=true", {
    id: s.id,
    revision: s.revision,
  });
}
export function mergeResult(dir: Directory, result: Diagnostic) {
  if (
    !dir.sources.some(
      (s) =>
        s.id === result.source && s.revision === result.revision && !s.paused,
    )
  )
    return;
  dir.diagnostics = [
    ...(dir.diagnostics ?? []).filter((v) => v.source !== result.source),
    result,
  ];
}
