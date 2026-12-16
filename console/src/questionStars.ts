import type { ModelField } from "./datasets";
import { summary, type Turn } from "./dialogue";

export type Starred = {
  id: string;
  version: number;
  time: string;
  review: boolean;
  intent: Turn["intent"] | null;
  proof: string | null;
};

export function origin(q: Turn["intent"]["query"]) {
  const terms = (q.hits || []).map(
    (h) => "词典 · " + h.word + " → " + h.term.field,
  );
  if (q.indicatorAlias)
    terms.push("指标别名 · " + q.indicatorAlias + " → " + q.measure);
  return terms.join(" / ");
}
export function resolved(q: Turn["intent"]["query"], fields: ModelField[]) {
  const field = fields.find(
    (f) => f.label === q.measure && f.role === "number",
  );
  return !q.op && field ? { ...q, op: field.op } : q;
}
export function starTitle(intent: Turn["intent"], fields: ModelField[]) {
  return summary({
    intent: { ...intent, query: resolved(intent.query, fields) },
  });
}
export function findStars(
  items: Starred[],
  text: string,
  fields: ModelField[] = [],
) {
  const keys = text.toLowerCase().trim().split(/\s+/).filter(Boolean);
  return items.filter(({ intent, version }) => {
    const haystack = (
      "v" +
      version +
      " " +
      (intent
        ? starTitle(intent, fields) + " " + origin(intent.query)
        : "条件已不可用")
    ).toLowerCase();
    return keys.every((k) => haystack.includes(k));
  });
}
export function changes(item: Starred, current: number) {
  if (!item.intent) return "条件已不可用";
  if (!item.review) return "可提问";
  return item.version === current
    ? "范围或口径待核对"
    : "v" + item.version + " → v" + current;
}
