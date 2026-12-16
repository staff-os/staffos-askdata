export interface RecentStep {
  id: string;
  previous: string | null;
  title: string;
  group: string;
  plan: { region?: string; channel?: string };
  at: string;
}
export function summary(item: RecentStep) {
  return [item.title, item.plan.region, item.plan.channel, item.group]
    .filter(Boolean)
    .join(" · ");
}
export function ancestry(items: RecentStep[], current?: RecentStep) {
  const byId = new Map(items.map((item) => [item.id, item]));
  const path: RecentStep[] = [];
  while (current && byId.delete(current.id)) {
    path.unshift(current);
    current = current.previous ? byId.get(current.previous) : undefined;
  }
  return path;
}
