import type { Editor, Tile } from "./canvas";
import type { Filter } from "./dialogue";

// drill 沿用首个下级。旧版没有 levels，编辑旧版时无需修改查询。
export function steps(tile: Tile) {
  return tile.drill ? [tile.drill, ...(tile.levels ?? [])] : [];
}

export function drillIssue(w: Editor, common: string[]) {
  const fields = steps(w);
  if (!fields.length) return "";
  const q = w.intent.query;
  const order = [q.group, ...fields];
  if (order.some((k) => !common.includes(k)))
    return "路径含其他组件不支持的维度，请调整层级或组件。";
  if (
    fields.length > 4 ||
    fields.includes(q.column ?? "") ||
    new Set(order).size !== order.length
  )
    return "最多下钻四级，不能与行、列或其他层级重复。";
  if (
    fields.length > 1 &&
    new Set([...order.slice(0, -1), ...w.intent.filters.map((f) => f.field)])
      .size > 4
  )
    return "预设和下钻合计超过四个条件，请缩短路径或减少预设。";
  return "";
}

// 点击路径中的某个父层只撤掉这一路径上的下级条件，保留无关筛选。
export function returnTo(path: Filter[], order: string[], target: string) {
  const at = order.indexOf(target);
  return at < 0 ? path : path.filter((f) => order.indexOf(f.field) < at);
}
