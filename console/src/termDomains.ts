import type { Term } from "./vocabulary";

export function inBranch(path: string, branch: string) {
  return !branch || path === branch || path.startsWith(branch + "/");
}

export function pathError(path: string) {
  const levels = path.split("/");
  if (levels.length > 3) return "含下级在内，业务域最多三级";
  for (const part of levels) {
    if (!part || part.trim() !== part)
      return "请用 / 分隔各级，不能有空层或首尾空格";
    if (part.length > 24) return "每级名称最多 24 字";
    if (
      [...part].some((c) => {
        const n = c.charCodeAt(0);
        return n < 32 || (n >= 127 && n <= 159);
      })
    )
      return "名称不能包含控制字符";
  }
  return "";
}

export function directory(terms: Term[]) {
  const counts = new Map<string, number>();
  for (const { domain } of terms) {
    if (pathError(domain)) continue;
    const levels = domain.split("/");
    levels.forEach((_, i) => {
      const path = levels.slice(0, i + 1).join("/");
      counts.set(path, (counts.get(path) ?? 0) + 1);
    });
  }
  return [...counts]
    .map(([path, count]) => ({ path, count, levels: path.split("/") }))
    .sort((a, b) => {
      for (let i = 0; i < Math.min(a.levels.length, b.levels.length); i++) {
        const left = a.levels[i],
          right = b.levels[i];
        if (left !== right)
          return left.localeCompare(right, "zh-CN") || (left < right ? -1 : 1);
      }
      return a.levels.length - b.levels.length;
    });
}

export function relocation(rows: Term[], source: string, target: string) {
  const moves = rows.flatMap((term, i) =>
    inBranch(term.domain, source)
      ? [
          {
            i,
            name: term.name,
            from: term.domain,
            to: target + term.domain.slice(source.length),
          },
        ]
      : [],
  );
  let error = pathError(target);
  if (!source || !moves.length) error = "请先选择业务域";
  else if (source === target) error = "请输入不同的目标路径";
  else if (inBranch(target, source)) error = "不能移入当前业务域的下级";
  else if (moves.some((m) => pathError(m.from)))
    error = "请先修正当前分支内不完整的业务域";
  else if (!error)
    error = moves.map((m) => pathError(m.to)).find(Boolean) ?? "";
  const merge = rows.some(
    (t) =>
      !pathError(t.domain) &&
      !inBranch(t.domain, source) &&
      inBranch(t.domain, target),
  );
  return { moves, merge, error };
}
