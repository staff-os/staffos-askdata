import type { Catalog } from "./api";
import type { Column, Source } from "./sources/model";

export const operations = {
  sum: "合计",
  avg: "平均",
  min: "最小",
  max: "最大",
};
export type Op = keyof typeof operations;
export type ModelField = { label: string; role: string; op: Op };
export type Field = ModelField & {
  column: string;
  right: boolean;
  source?: string;
};
export type Relation = {
  source: string;
  revision: number;
  tenant: string;
  dedicated: boolean;
  key: string;
};
export type InputSide = {
  ref: Relation;
  columns: Column[];
  file?: string;
  filename?: string;
};
export type Spec = {
  quality?: import("./quality").Quality | null;
  id: string | null;
  version: number;
  name: string;
  main: Relation;
  lookup: Relation | null;
  links?: import("./relations").Link[] | null;
  strict: boolean;
  fields: Field[];
  calculations?: import("./calculations").Calculation[] | null;
  readers: string[];
};
export type Totals = {
  sum: string;
  count: number;
  max: string | null;
  min: string | null;
};
export type Summary = {
  rows: number;
  matched: number;
  matches?: {
    source: string;
    matched: number;
    missing: number;
    upstream: number;
  }[];
  groups: number;
  blanks: number[];
  totals: Totals[];
};
export type Head = {
  id: string;
  version: number;
  spec: Spec;
  summary: Summary;
  active: boolean;
  time: string;
};
export type Choice = {
  scope?: string;
  masked?: string[];
  managed?: boolean;
  owner?: boolean;
  id: string;
  version: number;
  name: string;
  time: string;
  fields: ModelField[];
  vocabulary: import("./vocabulary").Book;
  indicators: import("./indicators").Directory;
};
export type Launch = {
  id: string;
  revision?: number;
  update?: { id: string; version: number };
  file?: string;
  filename?: string;
};
export function canModel(cat: Catalog) {
  return [
    "source:read",
    "source:manage",
    "source:inspect",
    "source:validate",
  ].every((key) => cat.permissions.includes("askdata:" + key));
}
export const blankSide = (): InputSide => ({
  ref: { source: "", revision: 0, tenant: "", dedicated: false, key: "" },
  columns: [],
});
export function tenantColumn(name: string) {
  return /^(?:tenant(?:id)?|租户(?:编号|编码|id)?)$/i.test(
    name.trim().replaceAll("_", ""),
  );
}
export function initializeSide(source: Source, previous?: Relation) {
  const side = blankSide();
  side.ref = {
    ...side.ref,
    ...previous,
    source: source.id,
    revision: source.revision,
  };
  return side;
}
export function eligible(side: InputSide) {
  return side.columns.filter(
    (c) => !tenantColumn(c.name) && c.name !== side.ref.tenant,
  );
}
export function validSide(side: InputSide, joined: boolean) {
  return (
    side.columns.length > 0 &&
    (side.ref.tenant
      ? side.columns.some((c) => c.name === side.ref.tenant)
      : side.ref.dedicated &&
        !side.columns.some((c) => tenantColumn(c.name))) &&
    (!joined || eligible(side).some((c) => c.name === side.ref.key))
  );
}
export function availableFields(
  left: InputSide,
  right: InputSide | InputSide[] | undefined,
  old: Field[],
): Field[] {
  return [left, ...(Array.isArray(right) ? right : [right])].flatMap(
    (side, i) =>
      side
        ? eligible(side).map((c) => {
            const existing = old.find(
              (v) =>
                v.source === side.ref.source &&
                v.right === !!i &&
                v.column === c.name,
            );
            return existing
              ? { ...existing }
              : {
                  column: c.name,
                  label: c.name
                    .replace(/[^\p{L}\p{N}_（）()·%\-]/gu, "")
                    .slice(0, 32),
                  right: !!i,
                  source: side.ref.source,
                  role: "",
                  op: "sum" as const,
                };
          })
        : [],
  );
}
export function fieldCheck(fields: ModelField[]) {
  if (!fields.length) return "至少启用一个维度或度量";
  if (fields.length > 24) return "最多启用 24 个字段";
  if (
    fields.some(
      (f) =>
        !/^([\p{L}\p{N}_（）()·%\-]){1,32}$/u.test(f.label) ||
        f.label === "记录数",
    )
  )
    return "显示名须为 1–32 个字，不能含空格或使用「记录数」";
  if (new Set(fields.map((f) => f.label)).size !== fields.length)
    return "显示名有重复，请修改后继续";
  return "";
}
