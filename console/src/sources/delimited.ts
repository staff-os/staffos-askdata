import { extract, type Row, type Sheet } from "./sheet";

export const encodings = {
  "utf-8": "UTF-8",
  gb18030: "GB18030 / GBK",
  "utf-16le": "UTF-16 LE",
  "utf-16be": "UTF-16 BE",
};
export type Encoding = keyof typeof encodings;
export const delimiters = {
  ",": "逗号 (,)",
  "\t": "制表符 (Tab)",
  ";": "分号 (;)",
  "|": "竖线 (|)",
};
export type Delimiter = keyof typeof delimiters;
export function decode(bytes: Uint8Array, encoding: Encoding) {
  let text: string;
  try {
    text = new TextDecoder(encoding, { fatal: true }).decode(bytes);
  } catch {
    throw Error("无法按 " + encodings[encoding] + " 解码，请更换文件编码");
  }
  if (!text || text.includes("\0") || text.includes("\ufffd"))
    throw Error("文件为空或含无法识别的字符，请核对编码");
  return text;
}
function encodingOf(bytes: Uint8Array): Encoding {
  if (bytes[0] === 255 && bytes[1] === 254) return "utf-16le";
  if (bytes[0] === 254 && bytes[1] === 255) return "utf-16be";
  if (bytes[0] === 239 && bytes[1] === 187 && bytes[2] === 191) return "utf-8";
  try {
    decode(bytes, "utf-8");
    return "utf-8";
  } catch {
    try {
      decode(bytes, "gb18030");
      return "gb18030";
    } catch {
      return "utf-8";
    }
  }
}

// 仅用引号外的分隔符做推测。多个候选均稳定时留给用户核对。
function guess(text: string, fallback: Delimiter) {
  const candidates = Object.keys(delimiters) as Delimiter[];
  const counts = candidates.map(() => new Map<number, number>());
  const widths = candidates.map(() => 0);
  let quoted = false,
    records = 0;
  for (let i = 0; i <= text.length && records < 64; i++) {
    const c = text[i];
    if (c === '"') {
      if (quoted && text[i + 1] === '"') {
        i++;
        continue;
      }
      quoted = !quoted;
    }
    if (quoted) continue;
    if (c === "\r" || c === "\n" || i === text.length) {
      if (c === "\r" && text[i + 1] === "\n") i++;
      widths.forEach((w, k) => {
        if (w) counts[k].set(w, (counts[k].get(w) || 0) + 1);
        widths[k] = 0;
      });
      records++;
    } else {
      const k = candidates.indexOf(c as Delimiter);
      if (k >= 0) widths[k]++;
    }
  }
  const scores = counts.map((m) => Math.max(0, ...m.values()));
  const best = Math.max(...scores);
  const picks = candidates.filter((_, i) => scores[i] === best);
  return {
    delimiter: picks.includes(fallback) ? fallback : picks[0],
    certain: best >= 2 && picks.length === 1,
  };
}
export async function readTextFile(file: File) {
  if (!/\.(csv|tsv|txt)$/i.test(file.name) || !file.size || file.size > 2000000)
    throw Error("请使用非空的 CSV、TSV 或 TXT 文件，最大 2 MB");
  const bytes = new Uint8Array(await file.arrayBuffer());
  const encoding = encodingOf(bytes);
  const fallback = /\.tsv$/i.test(file.name) ? "\t" : ",";
  let guessResult: { delimiter: Delimiter; certain: boolean } = {
    delimiter: fallback,
    certain: false,
  };
  try {
    guessResult = guess(decode(bytes, encoding), fallback);
  } catch {
    /* 保留原字节供手动更换编码。 */
  }
  return { bytes, encoding, ...guessResult };
}

// 以完整记录计数，避免把引号内换行当作下一条记录。错误不拼接单元格内容。
export function parseText(text: string, delimiter: Delimiter): Sheet {
  const rows: Row[] = [];
  let cells: string[] = [],
    number = 1,
    start = 0,
    quoted = false,
    closed = false,
    recordStart = 0;
  function finish(end: number) {
    if (cells.length >= 80)
      throw Error("第 " + number + " 条记录超过 80 列，请核对分隔符");
    const value = closed
      ? text.slice(start + 1, end - 1).replaceAll('""', '"')
      : text.slice(start, end);
    cells.push(value);
    closed = false;
  }
  for (let i = 0; i <= text.length; i++) {
    const c = text[i];
    if (quoted) {
      if (c === '"') {
        if (text[i + 1] === '"') i++;
        else {
          quoted = false;
          closed = true;
        }
      }
      continue;
    }
    if (c === delimiter) {
      finish(i);
      start = i + 1;
      continue;
    }
    if (c === "\r" || c === "\n" || i === text.length) {
      if (i > recordStart) {
        finish(i);
        if (rows.length >= 10100) throw Error("文件记录过多，请拆分后导入");
        rows.push({ number, cells });
      }
      cells = [];
      number++;
      if (c === "\r" && text[i + 1] === "\n") i++;
      start = recordStart = i + 1;
      continue;
    }
    if (c === '"' && i === start) quoted = true;
    else if (closed || c === '"')
      throw Error(
        "第 " + number + " 条记录的双引号位置有误，请核对分隔符和转义",
      );
  }
  if (quoted) throw Error("第 " + number + " 条记录的双引号未闭合");
  return { rows, merges: [] };
}
export function textRange(table: Sheet, header: number, end: number) {
  const fields = table.rows.find((r) => r.number === header)?.cells;
  if (fields) {
    for (const row of table.rows) {
      if (
        row.number > header &&
        row.number <= end &&
        row.cells.length !== fields.length
      )
        throw Error(
          "第 " +
            row.number +
            " 条记录有 " +
            row.cells.length +
            " 列，表头为 " +
            fields.length +
            " 列，请核对分隔符或导入范围",
        );
    }
  }
  return extract(table, header, end, true);
}
