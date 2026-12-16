import { ZipWriter, BlobWriter, TextReader } from "@zip.js/zip.js";
import { stamp, outcomeText, type Row } from "./audit";
const main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
const relation =
  "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
const packageRel =
  "http://schemas.openxmlformats.org/package/2006/relationships";
const mime =
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
const headings = [
  "时间（北京时间）",
  "事件编号",
  "账号编号",
  "接口",
  "状态码",
  "结果",
  "策略指纹",
];
function escapeCell(text: string) {
  return Array.from(text, (c) => (c.charCodeAt(0) < 32 ? " " : c))
    .join("")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}
// 编号和接口均写为行内字符串，保留超过 15 位的账号，内容不解释为公式。
function excelRow(index: number, values: string[]) {
  return (
    '<row r="' +
    index +
    '">' +
    values
      .map(
        (v, i) =>
          '<c r="' +
          String.fromCharCode(65 + i) +
          index +
          '" t="inlineStr"><is><t xml:space="preserve">' +
          escapeCell(v) +
          "</t></is></c>",
      )
      .join("") +
    "</row>"
  );
}
export async function workbook(records: Row[]) {
  const zip = new ZipWriter(new BlobWriter(mime), { useWebWorkers: false });
  const add = async (path: string, body: string) =>
    zip.add(
      path,
      new TextReader(
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' + body,
      ),
    );
  await add(
    "[Content_Types].xml",
    '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="' +
      mime +
      '.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>',
  );
  function link(type: string, target: string) {
    return (
      '<Relationships xmlns="' +
      packageRel +
      '"><Relationship Id="rId1" Type="' +
      relation +
      "/" +
      type +
      '" Target="' +
      target +
      '"/></Relationships>'
    );
  }
  await add("_rels/.rels", link("officeDocument", "xl/workbook.xml"));
  await add(
    "xl/workbook.xml",
    '<workbook xmlns="' +
      main +
      '" xmlns:r="' +
      relation +
      '"><sheets><sheet name="访问审计" sheetId="1" r:id="rId1"/></sheets></workbook>',
  );
  await add(
    "xl/_rels/workbook.xml.rels",
    link("worksheet", "worksheets/sheet1.xml"),
  );
  const cols = [25, 23, 23, 34, 12, 22, 74]
    .map(
      (w, i) =>
        '<col min="' +
        (i + 1) +
        '" max="' +
        (i + 1) +
        '" width="' +
        w +
        '" customWidth="1"/>',
    )
    .join("");
  const rows = records
    .map((r, i) =>
      excelRow(i + 2, [
        stamp(r.happened),
        r.seq,
        r.actor,
        r.action,
        String(r.outcome),
        outcomeText(r.outcome),
        r.policy,
      ]),
    )
    .join("");
  await add(
    "xl/worksheets/sheet1.xml",
    '<worksheet xmlns="' +
      main +
      '"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>' +
      cols +
      "</cols><sheetData>" +
      excelRow(1, headings) +
      rows +
      '</sheetData><autoFilter ref="A1:G' +
      (records.length + 1) +
      '"/></worksheet>',
  );
  return zip.close();
}
export async function save(records: Row[]) {
  const url = URL.createObjectURL(await workbook(records));
  const a = document.createElement("a");
  a.href = url;
  a.download =
    "访问审计-" +
    stamp(new Date().toISOString()).replaceAll(":", "-") +
    ".xlsx";
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}
