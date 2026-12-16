import { ZipReader, BlobReader, type FileEntry } from "@zip.js/zip.js";
import { decimal, serialDate, type Sheet, type Row } from "./sheet";
const elements = (node: Element | Document, name: string) =>
  Array.from(node.getElementsByTagNameNS("*", name));
const attr = (el: Element, name: string) => el.getAttribute(name) ?? "";
const enabled = (v: string) => v === "true" || v === "1";
function text(el: Element) {
  return elements(el, "t")
    .filter((t) => t.parentElement?.localName !== "rPh")
    .map((t) => t.textContent ?? "")
    .join("");
}
async function xml(entry?: FileEntry) {
  if (!entry) throw Error("工作簿缺少必要内容，请重新另存为 .xlsx");
  const max = 12000000;
  if (entry.uncompressedSize > max)
    throw Error("工作表或共享内容超过 12 MB，请拆分文件");
  const data = new Uint8Array(entry.uncompressedSize);
  let size = 0;
  await entry.getData(
    new WritableStream<Uint8Array>({
      write(chunk) {
        if (size + chunk.length > data.length) throw Error("解压大小异常");
        data.set(chunk, size);
        size += chunk.length;
      },
    }),
    { useWebWorkers: false, checkSignature: true },
  );
  if (size !== data.length) throw Error("工作簿内容不完整");
  const source = new TextDecoder("utf-8", { fatal: true }).decode(data);
  if (/<!DOCTYPE|<!ENTITY/i.test(source))
    throw Error("工作簿含不支持的 XML 声明");
  const doc = new DOMParser().parseFromString(source, "application/xml");
  if (elements(doc, "parsererror").length)
    throw Error("工作表格式错误，请重新保存");
  return doc;
}
function styles(doc: Document) {
  const codes = new Map(
    elements(doc, "numFmt").map((n) => [
      attr(n, "numFmtId"),
      attr(n, "formatCode"),
    ]),
  );
  const set = elements(doc, "cellXfs")[0];
  if (!set) return [];
  return elements(set, "xf").map((n) => {
    const id = attr(n, "numFmtId");
    const code = (codes.get(id) || "").replace(/"[^"]*"|\\.|(\[[^\]]*\])/g, "");
    const i = Number(id);
    if (
      (i >= 14 && i <= 17) ||
      i === 22 ||
      (i >= 27 && i <= 36) ||
      (i >= 50 && i <= 58) ||
      /[yd]/i.test(code)
    )
      return "date";
    if (/^0{2,64}$/.test(code)) return code;
    return "";
  });
}
type Context = { modern: boolean; formats: string[]; strings: string[] };
function value(c: Element, ctx: Context) {
  if (elements(c, "f").length) throw Error("为公式，请粘贴为值或调整范围");
  const type = attr(c, "t");
  if (type === "inlineStr") return text(c);
  const raw = elements(c, "v")[0]?.textContent ?? "";
  if (type === "e") throw Error("存在 Excel 错误值");
  if (!raw) return "";
  if (type === "s") {
    const v = ctx.strings[Number(raw)];
    if (v === undefined) throw Error("引用的文本不存在");
    return v;
  }
  if (type === "b") return enabled(raw) ? "TRUE" : "FALSE";
  if (type === "str" || type === "d") return raw;
  if (type && type !== "n") throw Error("类型不支持");
  const format = ctx.formats[Number(attr(c, "s"))];
  if (format === "date") return serialDate(raw, ctx.modern);
  const n = decimal(raw);
  return format && /^\d+$/.test(n) ? n.padStart(format.length, "0") : n;
}
function parse(doc: Document, ctx: Context): Sheet {
  if (elements(doc, "c").length > 100000)
    throw Error("工作表超过 100,000 个单元格，请拆分");
  const hidden = new Set<number>();
  for (const c of elements(doc, "col")) {
    if (!enabled(attr(c, "hidden"))) continue;
    const high = Math.min(80, Number(attr(c, "max")));
    for (let i = Math.max(1, Number(attr(c, "min"))); i <= high; i++)
      hidden.add(i);
  }
  const rows: Row[] = [];
  let previous = 0;
  let length = 0;
  for (const el of elements(doc, "row")) {
    const number = Number(attr(el, "r")) || previous + 1;
    if (!Number.isInteger(number) || number <= previous || number > 1048576)
      throw Error("工作表行号异常");
    previous = number;
    const row: Row = { number, cells: [] };
    let col = 0;
    for (const c of elements(el, "c")) {
      const ref = attr(c, "r");
      if (ref) {
        const m = /^([A-Z]{1,3})(\d+)$/.exec(ref);
        if (!m || Number(m[2]) !== number) throw Error("单元格位置异常");
        const at = m[1]
          .split("")
          .reduce((n, x) => n * 26 + x.charCodeAt(0) - 64, 0);
        if (at <= col) throw Error("单元格位置重复或乱序");
        col = at;
      } else col++;
      let v = "";
      try {
        v = value(c, ctx);
      } catch (e) {
        row.problem ??=
          (ref || "第 " + number + " 行") + " " + (e as Error).message;
        continue;
      }
      if (!v) continue;
      length += v.length;
      if (length > 12000000) throw Error("单元格内容过多，请拆分文件");
      if (col > 80) {
        row.problem ??= "第 " + number + " 行超出 80 列";
        continue;
      }
      if (enabled(attr(el, "hidden")) || hidden.has(col))
        row.problem ??= "第 " + number + " 行含隐藏内容，请取消隐藏或调整范围";
      row.cells[col - 1] = v;
    }
    if (row.cells.length || row.problem) rows.push(row);
  }
  const merges = elements(doc, "mergeCell").map((c): [number, number] => {
    const [a, b] = attr(c, "ref").match(/\d+/g) ?? [];
    return [Number(a), Number(b ?? a)];
  });
  if (!rows.length) throw Error("当前工作表为空，请切换工作表");
  return { rows, merges };
}
export async function openWorkbook(file: File) {
  if (
    !file.size ||
    file.size > 2000000 ||
    !file.name.toLowerCase().endsWith(".xlsx")
  )
    throw Error("请选择不超过 2 MB 的非空 .xlsx 工作簿");
  // 目录仅读元信息，各工作表在用户切换时按需解压。
  const reader = new ZipReader(new BlobReader(file), { useWebWorkers: false });
  const entries = new Map<string, FileEntry>();
  let total = 0,
    count = 0;
  try {
    for await (const e of reader.getEntriesGenerator()) {
      total += e.uncompressedSize;
      if (
        ++count > 512 ||
        total > 32000000 ||
        e.encrypted ||
        entries.has(e.filename) ||
        /vbaProject\.bin$/i.test(e.filename)
      )
        throw Error("请使用未加密、无宏、解压后不超过 32 MB 的工作簿");
      if (!e.directory) entries.set(e.filename, e);
    }
  } catch (e) {
    await reader.close();
    if (e instanceof Error && e.message.startsWith("请使用")) throw e;
    throw Error("无法打开工作簿，请另存为未加密的 .xlsx 文件");
  }
  try {
    const book = await xml(entries.get("xl/workbook.xml"));
    const rel = await xml(entries.get("xl/_rels/workbook.xml.rels"));
    const paths = new Map(
      elements(rel, "Relationship")
        .filter(
          (r) =>
            attr(r, "Type").endsWith("/worksheet") && !attr(r, "TargetMode"),
        )
        .map((r) => [attr(r, "Id"), attr(r, "Target")]),
    );
    const sheets = elements(book, "sheet")
      .filter((s) => ["", "visible"].includes(attr(s, "state")))
      .flatMap((s) => {
        const id = Array.from(s.attributes).find(
          (a) => a.localName === "id",
        )?.value;
        const target = id && paths.get(id);
        if (!target) return [];
        const path = target.startsWith("/") ? target.slice(1) : "xl/" + target;
        if (!/^xl\/worksheets\/[^/]+\.xml$/.test(path))
          throw Error("工作表路径不符合规范");
        return [{ name: attr(s, "name"), path }];
      });
    if (!sheets.length) throw Error("没有可读取的可见工作表");
    const modern = enabled(
      elements(book, "workbookPr")[0]?.getAttribute("date1904") ?? "",
    );
    const formats = entries.has("xl/styles.xml")
      ? styles(await xml(entries.get("xl/styles.xml")))
      : [];
    const strings = entries.has("xl/sharedStrings.xml")
      ? elements(await xml(entries.get("xl/sharedStrings.xml")), "si").map(text)
      : [];
    return {
      names: sheets.map((s) => s.name),
      close: () => reader.close(),
      async read(index: number) {
        return parse(await xml(entries.get(sheets[index].path)), {
          modern,
          formats,
          strings,
        });
      },
    };
  } catch (e) {
    await reader.close();
    if (e instanceof Error && /[\u4e00-\u9fff]/.test(e.message)) throw e;
    throw Error("文件结构异常，请重新另存为 .xlsx");
  }
}
export type Workbook = Awaited<ReturnType<typeof openWorkbook>>;
