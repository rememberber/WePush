import { readDelimitedHeader } from "./audience-input";

export type WizardDelimiter = "\t" | "," | ";";
export const maxWizardText = 2_000_000;
export const maxWizardRows = 5_000;
export function parseWizardRows(value: string, delimiter: WizardDelimiter): string[][] {
  if (value.length > maxWizardText || value.includes("\0")) throw new Error("名单文本过大或含无效字符，请使用高级模式分批导入。");
  const rows: string[][] = [];
  let offset = 0;
  const source = value.replace(/^\uFEFF/, "");
  while (offset < source.length) {
    const parsed = readDelimitedHeader(source.slice(offset), delimiter);
    if (parsed.values.length > 100) throw new Error("每行最多 100 列。");
    if (parsed.values.some(cell => cell.trim())) rows.push(parsed.values);
    if (rows.length > maxWizardRows + 1) throw new Error("向导一次最多导入 5,000 行。请使用高级模式导入更大的文件。");
    if (!parsed.end) break;
    offset += parsed.end;
  }
  return rows;
}

const variablePattern = /\{\{([A-Za-z0-9_.-]+)\}\}/g;
export function templateVariables(value: unknown): string[] {
  const found = new Set<string>();
  function visit(item: unknown) {
    if (typeof item === "string") {
      for (const token of item.matchAll(variablePattern)) if (found.size < 200) found.add(token[1]!);
    } else if (Array.isArray(item)) item.forEach(visit);
    else if (item && typeof item === "object") Object.values(item).forEach(visit);
  }
  visit(value);
  return [...found].sort();
}

export function renderTemplateSample(value: unknown, fields: Record<string, unknown>): unknown {
  if (typeof value === "string") return value.replace(variablePattern, (token, key: string) => {
    if (!Object.hasOwn(fields, key)) return token;
    const sample = fields[key];
    return typeof sample === "string" || typeof sample === "number" || typeof sample === "boolean" || sample === null ? String(sample) : token;
  });
  if (Array.isArray(value)) return value.map(item => renderTemplateSample(item, fields));
  if (value && typeof value === "object") return Object.fromEntries(Object.entries(value).map(([key, child]) => [key, renderTemplateSample(child, fields)]));
  return value;
}
