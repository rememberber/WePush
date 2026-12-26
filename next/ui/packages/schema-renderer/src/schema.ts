export interface JsonSchema {
  $ref?: string; $defs?: Record<string, JsonSchema>; title?: string; description?: string;
  type?: "object" | "string" | "boolean" | "integer" | "number" | "array";
  format?: string; default?: unknown; const?: unknown; enum?: unknown[];
  properties?: Record<string, JsonSchema>; required?: string[];
  additionalProperties?: boolean | JsonSchema; items?: JsonSchema;
  oneOf?: JsonSchema[]; anyOf?: JsonSchema[];
  [key: string]: unknown;
}

const labels: Record<string, string> = {
  baseUrl: "服务地址", connectTimeout: "连接超时时间", connectionTimeout: "连接超时时间",
  readTimeout: "读取超时时间", allowPrivateAddresses: "允许访问内网地址", defaultHeaders: "默认请求头",
  headers: "请求头", query: "查询参数", auth: "认证方式", type: "类型", secret: "密钥引用",
  namespace: "密钥命名空间", name: "名称", version: "版本", method: "请求方法", path: "请求路径",
  bodyTemplate: "请求体模板", successStatuses: "成功状态码", idempotencyHeader: "幂等请求头",
  responseLimitBytes: "响应大小上限（字节）", host: "服务器地址", port: "端口", security: "加密方式",
  username: "用户名", password: "密码密钥引用", fromAddress: "发件人邮箱", fromName: "发件人名称",
  subjectTemplate: "主题模板", textBodyTemplate: "纯文本正文", htmlBodyTemplate: "HTML 正文", replyTo: "回复邮箱",
  cc: "抄送", bcc: "密送", accessKeyId: "访问密钥 ID", accessKeySecret: "访问密钥 Secret 引用",
  region: "地域", regionId: "地域 ID", signName: "短信签名", templateId: "短信模板 ID",
  templateCode: "短信模板编号", templateParamJsonTemplate: "短信变量 JSON 模板", smsUpExtendCode: "短信扩展码",
  extId: "扩展 ID", webhook: "Webhook 地址密钥引用", signingSecret: "签名密钥引用", keyword: "安全关键词",
  titleTemplate: "标题模板", contentTemplate: "内容模板", rawJsonTemplate: "原始 JSON 模板",
  payloadJsonTemplate: "消息 JSON 模板", urlTemplate: "跳转链接模板", pictureUrlTemplate: "图片链接模板",
  buttonTextTemplate: "按钮文字模板", buttonUrlTemplate: "按钮链接模板", mentionAll: "提醒所有人",
  mentionField: "提醒对象对应受众字段", appId: "应用 ID", appSecret: "应用密钥引用",
  corpId: "企业 ID", corpSecret: "企业密钥引用", agentId: "企业应用 ID",
  enableDuplicateCheck: "启用重复消息检查", duplicateCheckInterval: "重复检查间隔（秒）",
  gatewayHost: "网关地址", gatewayPort: "网关端口", serviceId: "业务 ID", sourceAddr: "源地址",
};
const hints: Record<string, string> = {
  baseUrl: "以 http:// 或 https:// 开头的服务地址。", connectTimeout: "ISO 8601 时长，例如 PT5S 表示 5 秒。",
  connectionTimeout: "ISO 8601 时长，例如 PT10S 表示 10 秒。", readTimeout: "ISO 8601 时长，例如 PT30S 表示 30 秒。",
  allowPrivateAddresses: "仅对明确受信任的内部服务启用；公网接口保持关闭。",
  auth: "选择认证方式；敏感凭据仅通过已配置的密钥引用使用。",
  defaultHeaders: "新增键值项设置 HTTP 默认请求头。不要输入明文密钥。",
  headers: "新增键值项设置 HTTP 请求头，可使用受众变量。不要输入明文密钥。",
  query: "新增键值项设置 URL 查询参数。", namespace: "已保存 Secret 的命名空间。",
  version: "已保存 Secret 的版本，例如 v1。", path: "相对于服务地址的路径，例如 /api/push。",
  successStatuses: "添加视为成功的 HTTP 响应状态码（100–599）。",
  mentionField: "填写受众快照中保存提醒目标的字段名，不要填写真实手机号或 ID。",
  keyword: "机器人安全策略要求的可选关键词。", cc: "逐项添加抄送邮箱。", bcc: "逐项添加密送邮箱。",
};
const enumLabels: Record<string, string> = {
  NONE:"无需认证 / 不启用", BEARER:"Bearer Token", STARTTLS:"STARTTLS", TLS:"TLS", TEXT:"文本",
  MARKDOWN:"Markdown", LINK:"链接", ACTION_CARD:"行动卡片", RAW:"原始 JSON", POST:"POST", INTERACTIVE:"交互卡片",
  TEMPLATE:"模板消息", SUBSCRIBE:"订阅消息", CUSTOM:"客服消息", UNIFORM:"统一服务消息", APP:"应用消息"
};
export function fieldLabel(name: string, schema: JsonSchema): string {
  if (schema["x-wepush-secret"] === true) return "密钥名称";
  return (Object.hasOwn(labels,name) ? labels[name] : undefined) ?? schema.title ?? name.replace(/([A-Z])/g, " $1").replace(/^./, (letter) => letter.toUpperCase());
}
export function fieldHint(name: string, schema: JsonSchema): string | undefined {
  if (schema["x-wepush-secret"] === true) return "填写已创建 Secret 的名称，不是明文密钥。";
  return (Object.hasOwn(hints,name) ? hints[name] : undefined) ?? schema.description;
}
export function enumLabel(entry: unknown): string {
  const value = String(entry); return Object.hasOwn(enumLabels,value) ? enumLabels[value]! : value;
}
export function resolveSchema(schema: JsonSchema, root: JsonSchema): JsonSchema {
  if (!schema.$ref?.startsWith("#/$defs/")) return schema;
  const name = schema.$ref.slice("#/$defs/".length);
  return { ...root.$defs?.[name], ...Object.fromEntries(Object.entries(schema).filter(([key]) => key !== "$ref")) };
}
export function isObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}
export function entriesChanged(value: Record<string, unknown>, name: string, next: unknown): Record<string, unknown> {
  return Object.fromEntries([...Object.entries(value).filter(([key]) => key !== name), ...(next === undefined ? [] : [[name, next]])]);
}
export function validMapKey(key: string): boolean {
  return !!key.trim() && key !== "__proto__" && key !== "prototype" && key !== "constructor";
}
export function defaultsForSchema(schema: JsonSchema): Record<string, unknown> {
  return defaultsForObject(schema, schema);
}
export function defaultsForObject(schema: JsonSchema, root: JsonSchema): Record<string, unknown> {
  return Object.fromEntries(Object.entries(schema.properties ?? {}).flatMap(([name, field]) => {
    const resolved = resolveSchema(field, root);
    const value = defaultForSchema(resolved, root, schema.required?.includes(name) ?? false);
    return value === undefined ? [] : [[name, value]];
  }));
}
export function defaultForSchema(schema: JsonSchema, root: JsonSchema, required = false): unknown {
  if ("const" in schema) return structuredClone(schema.const);
  if (schema.default !== undefined) return structuredClone(schema.default);
  if (schema.type !== "object" || !schema.properties) return undefined;
  const nested = defaultsForObject(schema, root);
  if (required || (Object.keys(nested).length && validateNode(schema, nested, root, "").length === 0)) return nested;
  return undefined;
}
export interface SchemaIssue { path: string; message: string }
export function validateSchema(schema: JsonSchema, value: unknown): SchemaIssue[] {
  return validateNode(schema, value, schema, "");
}
function validateNode(raw: JsonSchema, value: unknown, root: JsonSchema, path: string, depth = 0): SchemaIssue[] {
  if (depth > 20) return [{ path, message: "嵌套层级过深" }];
  const schema = resolveSchema(raw, root);
  const issue = (message: string): SchemaIssue[] => [{ path, message }];
  if (value === undefined) return [];
  const rec = (s: JsonSchema, v: unknown, p: string) => validateNode(s, v, root, p, depth + 1);
  if ("const" in schema && value !== schema.const) return issue("值必须为 " + String(schema.const));
  if (schema.enum && !schema.enum.some((entry) => entry === value)) return issue("请选择有效值");
  if (schema.oneOf && schema.oneOf.filter((option) => rec(option, value, path).length === 0).length !== 1) return issue("请选择一种有效配置并完成其字段");
  if (schema.anyOf && !schema.anyOf.some((option) => rec(option, value, path).length === 0)) {
    return issue("请至少完成一组配置：" + schema.anyOf.map((option) => option.required?.map((name) => fieldLabel(name, schema.properties?.[name] ?? {})).join("、")).filter(Boolean).join(" 或 "));
  }
  if (schema.type === "object" || schema.properties || schema.required || typeof schema.additionalProperties === "object") {
    if (!isObject(value)) return issue("请输入对象");
    const errors: SchemaIssue[] = [];
    const props = schema.properties ?? {};
    const childPath = (name:string) => path ? path + "." + name : name;
    for (const required of schema.required ?? []) {
      const child = value[required];
      if (!Object.hasOwn(value, required) || child === undefined || child === null || typeof child === "string" && !child.trim()) {
        errors.push({ path: childPath(required), message: "必填" });
      }
    }
    for (const [name, child] of Object.entries(value)) {
      if (child === undefined) continue;
      if (Object.hasOwn(props, name)) errors.push(...rec(props[name]!, child, childPath(name)));
      else if (!validMapKey(name) || schema.additionalProperties === false) errors.push({ path: childPath(name), message: "不允许此字段" });
      else if (typeof schema.additionalProperties === "object") errors.push(...rec(schema.additionalProperties, child, childPath(name)));
    }
    return errors;
  }
  if (schema.type === "array") {
    if (!Array.isArray(value)) return issue("请输入列表");
    if (typeof schema.minItems === "number" && value.length < schema.minItems) return issue("至少添加 " + schema.minItems + " 项");
    if (typeof schema.maxItems === "number" && value.length > schema.maxItems) return issue("最多添加 " + schema.maxItems + " 项");
    if (schema.uniqueItems === true && new Set(value.map((item) => JSON.stringify(item))).size !== value.length) return issue("列表中存在重复值");
    return schema.items ? value.flatMap((item, index) => item === undefined ? [{ path: path + "." + index, message: "请输入数值" }] : rec(schema.items!, item, path + "." + index)) : [];
  }
  if (schema.type === "boolean" && typeof value !== "boolean") return issue("请输入是/否");
  if (schema.type === "integer" || schema.type === "number") {
    if (typeof value !== "number" || !Number.isFinite(value) || (schema.type === "integer" && !Number.isSafeInteger(value))) return issue(schema.type === "integer" ? "请输入整数" : "请输入有效数字");
    if (typeof schema.minimum === "number" && value < schema.minimum) return issue("最小值为 " + schema.minimum);
    if (typeof schema.maximum === "number" && value > schema.maximum) return issue("最大值为 " + schema.maximum);
  }
  if (schema.type === "string") {
    if (typeof value !== "string") return issue("请输入文本");
    if (typeof schema.minLength === "number" && Array.from(value).length < schema.minLength) return issue("至少输入 " + schema.minLength + " 个字符");
    if (typeof schema.maxLength === "number" && Array.from(value).length > schema.maxLength) return issue("最多输入 " + schema.maxLength + " 个字符");
    if (typeof schema.pattern === "string") {
      try { if (!(new RegExp(schema.pattern)).test(value)) return issue("格式不正确：" + schema.pattern); } catch { /* backend authoritative */ }
    }
    if (schema.format === "email" && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)) return issue("邮箱格式不正确");
    if (schema.format === "uri") { try { new URL(value); } catch { return issue("请输入完整的 URI"); } }
    if (schema["x-wepush-code-language"] === "json" && value.trim()) {
      // A dummy numeric value fits both quoted and unquoted variable positions.
      // The Service validates actual provider payloads after rendering real recipients.
      try { JSON.parse(value.replace(/\{\{([A-Za-z0-9_.-]+)}}/g,"0")); }
      catch { return issue("JSON 模板格式不正确"); }
    }
  }
  return [];
}
export function templateVariables(template: string): string[] {
  return [...new Set([...template.matchAll(/\{\{([A-Za-z0-9_.-]+)}}/g)].map(match => match[1]!))];
}
export function previewTemplate(template: string, samples: Record<string, string>, jsonEscape = false): string {
  return template.replace(/\{\{([A-Za-z0-9_.-]+)}}/g, (token, name: string) => {
    const sample = Object.hasOwn(samples, name) ? samples[name]! : token;
    return jsonEscape ? JSON.stringify(sample).slice(1, -1) : sample;
  });
}
