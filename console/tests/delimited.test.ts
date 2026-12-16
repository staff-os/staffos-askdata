import { expect, it } from "vitest";
import {
  decode,
  readTextFile,
  parseText,
  textRange,
  type Delimiter,
} from "../src/sources/delimited";
function file(name: string, b: Uint8Array) {
  return { name, size: b.length, arrayBuffer: async () => b.buffer } as File;
}
const utf = (s: string) => new TextEncoder().encode(s);
it("GBK、UTF-16 字节标记和中文表头按原值读取", async () => {
  const gb = await readTextFile(
    file(
      "中文.csv",
      Uint8Array.from([0xc3, 0xc5, 0xb5, 0xea, 59, 113, 10, 65, 59, 49]),
    ),
  );
  expect(gb.encoding).toBe("gb18030");
  expect(gb.delimiter).toBe(";");
  expect(decode(gb.bytes, gb.encoding)).toBe("门店;q\nA;1");
  for (const little of [true, false]) {
    const bytes = Uint8Array.from(
      Array.from("\ufeff店\t量\n甲\t2").flatMap((c) => {
        const n = c.charCodeAt(0),
          parts = [n & 255, n >> 8];
        return little ? parts : parts.reverse();
      }),
    );
    const result = await readTextFile(file("表.tsv", bytes));
    expect(result.encoding).toBe(little ? "utf-16le" : "utf-16be");
    expect(result.delimiter).toBe("\t");
    expect(decode(result.bytes, result.encoding)).toBe("店\t量\n甲\t2");
  }
});
it("带引号的分隔符、换行、前导零、超长金额及空列无损往返", async () => {
  for (const sep of [",", ";", "|", "\t"] as Delimiter[]) {
    const s =
      ["编号", "金额", "备注", "末列"].join(sep) +
      "\r\n" +
      ["0012", "999999999999999999.01", '"甲,乙;丙|丁\t""上""\r\n下"', ""].join(
        sep,
      );
    const result = await readTextFile(file("表.csv", utf(s)));
    expect(result.delimiter).toBe(sep);
    const table = parseText(s, sep);
    const data = textRange(table, 1, 2);
    expect(data.count).toBe(1);
    expect(data.missing).toBe(1);
    expect(parseText(data.file, ",").rows[1].cells).toEqual([
      "0012",
      "999999999999999999.01",
      '甲,乙;丙|丁\t"上"\r\n下',
      "",
    ]);
  }
});
it("按逻辑记录范围排除说明、空行和合计且拒绝不齐的列", () => {
  const t = parseText("报表\r\n门店|件数\r\n\r\n甲|0\r\n乙|5\r\n合计", "|");
  const r = textRange(t, 2, 5);
  expect(r.skipped).toBe(1);
  expect(r.file).toBe("门店,件数\r\n甲,0\r\n乙,5");
  expect(() => textRange(t, 2, 6)).toThrow("第 6 条记录有 1 列");
  expect(() => textRange(parseText("a,b\n1,2,3", ","), 1, 2)).toThrow(
    "表头为 2 列",
  );
  expect(textRange(parseText('a\n""\nb', ","), 1, 3).file).toBe('a\r\n""\r\nb');
});
it("模糊分隔符不能静默按普通逗号 CSV 使用", async () => {
  const x = await readTextFile(file("表.csv", utf("a,b;c\n1,2;3")));
  expect(x.certain).toBe(false);
  expect(
    (await readTextFile(file("表.csv", utf("\ufeffa,b\n0,1")))).certain,
  ).toBe(true);
});
it("解码和引号错误不回显内容，限制转换后的字节数、列数与记录数", () => {
  expect(() => decode(utf("a\0b"), "utf-8")).toThrow("编码");
  for (const raw of ['"私密', '"私密"x', '私"密']) {
    expect(() => parseText("a\n" + raw, ",")).toThrow(
      /^第 2 条记录的双引号[^私密]+$/,
    );
  }
  expect(() => parseText(",".repeat(80), ",")).toThrow("80 列");
  expect(() => parseText("a\n".repeat(10101), ",")).toThrow("拆分");
  expect(() =>
    textRange(parseText("a\n" + "字".repeat(670000), ","), 1, 2),
  ).toThrow("2 MB");
});
