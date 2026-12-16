export type Row = { number: number; cells: string[]; problem?: string };
export type Sheet = { rows: Row[]; merges: [number, number][] };
export function columnName(index: number): string {
  return (
    (index >= 26 ? columnName(Math.floor(index / 26) - 1) : "") +
    String.fromCharCode(65 + (index % 26))
  );
}
// 仅展开十进制指数，金额或编号不经浮点数往返。
export function decimal(raw: string) {
  const parts = /^(-?)(\d+)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(raw);
  if (!parts || Math.abs(Number(parts[4] || 0)) > 308)
    throw Error("数值格式异常");
  if (!parts[4]) return raw;
  const digits = parts[2] + (parts[3] || "");
  const point = parts[2].length + Number(parts[4]);
  const n =
    point < 1
      ? "0." + "0".repeat(-point) + digits
      : point >= digits.length
        ? digits.padEnd(point, "0")
        : digits.slice(0, point) + "." + digits.slice(point);
  return parts[1] + n.replace(/^0+(?=\d)/, "");
}
export function serialDate(raw: string, modern: boolean) {
  const serial = Number(raw);
  if (
    !Number.isFinite(serial) ||
    serial < 0 ||
    serial >= 2958466 ||
    (!modern && Math.floor(serial) === 60)
  )
    throw Error("日期超出有效范围");
  const origin = modern
    ? Date.UTC(1904, 0, 1)
    : Date.UTC(1899, 11, serial < 60 ? 31 : 30);
  const dt = new Date(origin + Math.round(serial * 86400000));
  if (dt.getUTCFullYear() > 9999) throw Error("日期超出有效范围");
  return dt
    .toISOString()
    .replace(/T00:00:00\.000Z$/, "")
    .replace(/(\.000)?Z$/, "")
    .replace("T", " ");
}
function escape(value: string) {
  return /[",\r\n]/.test(value)
    ? '"' + value.replaceAll('"', '""') + '"'
    : value;
}
export function extract(
  sheet: Sheet,
  header: number,
  last: number,
  textFile = false,
) {
  if (!Number.isInteger(header) || header < 1 || header > 50)
    throw Error("标题行应为第 1 到 50 行");
  const end = sheet.rows.at(-1)?.number ?? 0;
  if (!Number.isInteger(last) || last <= header || last > end)
    throw Error("结束行须在标题行之后，且不超过第 " + end + " 行");
  if (sheet.merges.some(([start, stop]) => start <= last && stop >= header))
    throw Error("所选范围包含合并单元格，请取消合并或调整标题行和结束行");
  const rows = sheet.rows.filter((r) => r.number >= header && r.number <= last);
  const first = rows[0];
  if (first?.number !== header)
    throw Error("第 " + header + " 行为空，请重新选择标题行");
  if (first.problem) throw Error(first.problem);
  const fields = Array.from(first.cells, (s) =>
    textFile ? s : (s?.trim() ?? ""),
  );
  if (!fields.length || fields.length > 80)
    throw Error("请将标题行控制在 1 到 80 列");
  const seen = new Set<string>();
  fields.forEach((v, i) => {
    if (!v.trim() || v.length >= 100 || seen.has(v) || /[\r\n]/.test(v))
      throw Error(
        columnName(i) + header + " 标题为空、重复、过长或换行，请检查标题行",
      );
    seen.add(v);
  });
  if (rows.length < 2) throw Error("选定范围内没有数据行");
  if (rows.length > 10001) throw Error("数据超过 10,000 行，请缩小范围");
  let missing = 0;
  const lines = [fields.map(escape).join(",")];
  const blanks = fields.map(() => 0);
  let length = lines[0].length;
  for (const row of rows.slice(1)) {
    if (row.problem) throw Error(row.problem);
    if (row.cells.length > fields.length)
      throw Error("第 " + row.number + " 行超出标题列，请核对标题行");
    const line = fields
      .map((_, i) => {
        const v = row.cells[i] ?? "";
        if (!v.trim()) {
          missing++;
          blanks[i]++;
        }
        return textFile && fields.length === 1 && !v ? '""' : escape(v);
      })
      .join(",");
    length += line.length + 2;
    if (length > 2000000) throw Error("所选数据转换后超过 2 MB，请缩小范围");
    lines.push(line);
  }
  const file = lines.join("\r\n");
  if (new TextEncoder().encode(file).length > 2000000)
    throw Error("所选数据转换后超过 2 MB，请缩小范围");
  return {
    file,
    fields,
    missing,
    blanks,
    count: rows.length - 1,
    skipped: last - header - rows.length + 1,
  };
}
