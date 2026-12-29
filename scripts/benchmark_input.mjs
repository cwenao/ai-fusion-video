import { readFileSync } from "node:fs";
import { extname } from "node:path";
import { pathToFileURL } from "node:url";

export function requireData(ok, message) {
  if (!ok) {
    throw new Error(message);
  }
}

function csv(text) {
  const rows = [];
  let row = [];
  let value = "";
  let quoted = false;
  let closed = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (quoted) {
      if (c !== '"') {
        value += c;
      } else if (text[i + 1] === '"') {
        value += '"';
        i++;
      } else {
        quoted = false;
        closed = true;
      }
    } else if (c === "," || c === "\n" || c === "\r") {
      row.push(value);
      value = "";
      closed = false;
      if (c !== ",") {
        rows.push(row);
        row = [];
        if (c === "\r" && text[i + 1] === "\n") {
          i++;
        }
      }
    } else if (c === '"' && value === "" && !closed) {
      quoted = true;
    } else {
      requireData(!closed && c !== '"', "CSV 引号格式错误");
      value += c;
    }
  }
  requireData(!quoted, "CSV 引号未闭合");
  if (value || closed || row.length) {
    rows.push([...row, value]);
  }
  const header = rows.shift();
  requireData(header?.every(Boolean) && new Set(header).size === header.length, "CSV 列名缺失或重复");
  return rows.map((cells, i) => {
    requireData(cells.length === header.length, "CSV 数据行 " + (i + 1) + " 列数错误");
    return Object.fromEntries(header.map((key, index) => [key, cells[index]]));
  });
}

export function readRows(file) {
  const text = readFileSync(file, "utf8").replace(/^\uFEFF/, "");
  switch (extname(file).toLowerCase()) {
    case ".csv":
      return csv(text);
    case ".jsonl":
      return text.trimEnd().split(/\r?\n/).map(line => JSON.parse(line));
    case ".json":
      return JSON.parse(text);
    default:
      throw new Error("仅接受 JSON 数组、JSONL 或 CSV");
  }
}

export function identifier(value, key) {
  requireData(typeof value === "string" && value.trim() === value && value.length > 0, key + " 必须为非空字符串");
  return value;
}

export function integer(value, key) {
  requireData((typeof value === "number" || typeof value === "string")
    && /^(0|[1-9]\d*)$/.test(String(value)) && Number.isSafeInteger(Number(value)), key + " 必须为非负安全整数");
  return Number(value);
}

export function main(url, evaluate) {
  if (process.argv[1] && url === pathToFileURL(process.argv[1]).href) {
    try {
      requireData(process.argv.length === 3, "请传入一个数据文件路径");
      const report = evaluate(readRows(process.argv[2]));
      console.log(JSON.stringify(report, null, 2));
      process.exitCode = report.result === "PASS" ? 0 : 1;
    } catch (error) {
      console.error(JSON.stringify({ result: "FAIL", error: error.message }));
      process.exitCode = 2;
    }
  }
}
