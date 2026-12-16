import { sameValues, type CascadeMode } from "./canvas";
import { filterText, valuesOf, type Filter } from "./dialogue";
export type PersonalView = {
  key: string;
  title: string;
  mode: CascadeMode;
  path: Filter[];
};
export type Shelf = {
  items: PersonalView[];
  pinned: string | null;
  reset: boolean;
  revision: string;
};
export type EditView = {
  action: "create" | "rename" | "update" | "pin" | "delete";
  key?: string;
  title?: string;
  pinned?: boolean;
};
export function describe(path: Filter[], mode: CascadeMode) {
  return path.length
    ? path.map((c) => filterText(c)).join(mode === "mutual" ? " 且 " : " → ")
    : "未筛选";
}
export function sameView(v: PersonalView, path: Filter[], mode: CascadeMode) {
  return (
    v.mode === mode &&
    v.path.length === path.length &&
    v.path.every(
      (c, i) =>
        c.field === path[i].field &&
        sameValues(c, valuesOf(path[i]), path[i].through),
    )
  );
}
export function duplicate(items: PersonalView[], title: string, key?: string) {
  return items.some(
    (i) =>
      i.key !== key && i.title.toLowerCase() === title.trim().toLowerCase(),
  );
}
