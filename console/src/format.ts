export function money(n: number | null, unit = "分") {
  if (n == null) return "—";
  return unit === "%"
    ? n + "%"
    : (n / 100).toLocaleString("zh-CN", { maximumFractionDigits: 2 }) + " 元";
}
export function growth(n: number | null) {
  return n == null ? "不可比" : (n > 0 ? "+" : "") + n + "%";
}
export function amount(v: number) {
  return (
    (v / 1000000).toLocaleString("zh-CN", { maximumFractionDigits: 6 }) +
    " 万元"
  );
}
