export type Board = {
  id: string;
  series: string;
  title: string;
  chart: string;
  shared: boolean;
  layout: string;
  state: string;
  reviewable: boolean;
  size: number;
  revision: number;
  owned: boolean;
  latest: boolean;
};
export function representatives(boards: Board[], scope: string, term: string) {
  const groups = new Map<string, Board>();
  const normalized = term.trim().toLowerCase();
  for (const b of boards) {
    if (
      (scope === "mine" && !b.owned) ||
      (scope === "shared" && !b.shared) ||
      (scope === "review" && !b.reviewable) ||
      !b.title.toLowerCase().includes(normalized)
    )
      continue;
    const key = b.series || b.id;
    if ((groups.get(key)?.revision || 0) < b.revision) groups.set(key, b);
  }
  return Array.from(groups.values());
}
export function label(b: Board) {
  return b.title + (b.revision > 1 ? " · v" + b.revision : "");
}

export type Link = { region?: string; channel?: string };
type Scope = { region: string; channel: string; channelFirst: boolean };
const empty = (): Scope => ({ region: "", channel: "", channelFirst: false });

// 只记当前作品的筛选条件。重播仍需由后端按最新权限重新计算。
export class LinkHistory {
  steps: Scope[] = [empty()];
  index = 0;
  get current() {
    return this.steps[this.index];
  }
  get canUndo() {
    return this.index > 0;
  }
  get canRedo() {
    return this.index < this.steps.length - 1;
  }
  reset() {
    this.steps = [empty()];
    this.index = 0;
  }
  move(by: 1 | -1) {
    if (!this.steps[this.index + by]) return false;
    this.index += by;
    return true;
  }
  apply(region: string, channel: string) {
    const prev = this.current;
    if (region === prev.region && channel === prev.channel) return;
    const channelFirst =
      !!channel && (!region || (!!prev.channel && prev.channelFirst));
    this.steps.splice(this.index + 1);
    this.steps.push({ region, channel, channelFirst });
    if (this.steps.length > 21) this.steps.shift();
    this.index = this.steps.length - 1;
  }
}
