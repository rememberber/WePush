import { useState } from "react";
import { Button, FieldLabel } from "@wepush-next/ui";
import { defaultsForObject, defaultForSchema, enumLabel, entriesChanged, fieldHint, fieldLabel, isObject, resolveSchema,
  templateVariables, previewTemplate, validateSchema, validMapKey } from "./schema";
import type { JsonSchema } from "./schema";
export type { JsonSchema, SchemaIssue } from "./schema";
export { defaultsForSchema, validateSchema, previewTemplate, templateVariables } from "./schema";
import "./schema-form.css";

export interface SchemaFormProps {
  schema: JsonSchema;
  value: Record<string, unknown>;
  onChange: (value: Record<string, unknown>) => void;
  disabled?: boolean;
}
export function SchemaForm({ schema, value, onChange, disabled = false }: SchemaFormProps) {
  const errors = validateSchema(schema, value);
  return <div className="schema-form">
    {Object.entries(schema.properties ?? {}).map(([name, field]) => <SchemaField key={name} name={name} path={name}
      schema={resolveSchema(field, schema)} root={schema} required={schema.required?.includes(name) ?? false}
      value={value[name]} disabled={disabled} onChange={(next) => onChange(entriesChanged(value, name, next))} />)}
    {errors.length > 0 ? <div className="schema-validation" role="status"><strong>请完善配置（{errors.length} 项）</strong>
      <ul>{errors.slice(0, 8).map((error, i) => <li key={i}>{error.path ? error.path + "：" : ""}{error.message}</li>)}</ul>
    </div> : null}
  </div>;
}
interface SchemaFieldProps {
  name: string; path: string; schema: JsonSchema; root: JsonSchema; value: unknown;
  required: boolean; disabled: boolean; onChange: (value: unknown) => void;
}
function SchemaField({ name, path, schema, root, value, required, disabled, onChange }: SchemaFieldProps) {
  const label = fieldLabel(name, schema), id = "schema-field-" + path.replace(/[^\w.-]/g, "_");
  const description = fieldHint(name, schema);
  const shown = value;
  const issues = validateSchema({ type: "object", $defs: root.$defs, properties: { [name]: schema }, required: required ? [name] : [] }, value === undefined ? {} : { [name]: value });
  const invalid = issues.length > 0;
  const error = issues.find((issue) => issue.path === name)?.message;
  const info = <>{description && <small className="schema-field__description">{description}</small>}{error && <small className="schema-field__error">{error}</small>}</>;
  const head = <FieldLabel htmlFor={id}>{label}{required ? " *" : ""}</FieldLabel>;
  if ("const" in schema) return null;
  if (schema.oneOf) {
    const options = schema.oneOf.map((option) => resolveSchema(option, root));
    const active = options.findIndex((option) => {
      if (!isObject(value)) return false;
      const consts = Object.entries(option.properties ?? {}).filter(([, property]) => "const" in property);
      return consts.length ? consts.every(([key, property]) => value[key] === property.const) : validateSchema(option, value).length === 0;
    });
    return <div className="schema-field schema-complex">{head}
      <select id={id} aria-invalid={invalid} value={active < 0 ? "" : String(active)} disabled={disabled}
        onChange={(event) => {const index = event.currentTarget.value; onChange(index === "" ? undefined : defaultsForObject(options[Number(index)]!, root));}}>
        <option value="">请选择{required ? "" : "（可选）"}</option>
        {options.map((option, index) => <option key={index} value={index}>{option.title ?? enumLabel(option.properties?.type?.const ?? ("配置 " + (index + 1)))}</option>)}
      </select>
      {active >= 0 && <NestedFields props={{...{ name, path, root, value, required, disabled, onChange }, schema: options[active]!}} />}
      {info}
    </div>;
  }
  if (schema.type === "object" && schema.properties) return <div className="schema-field schema-complex">
    <FieldLabel>{label}{required ? " *" : ""}</FieldLabel>{info}
    {!isObject(shown) && !required ? <Button disabled={disabled} onClick={() => onChange(defaultsForObject(schema, root))}>＋ 添加配置</Button> :
      <><NestedFields props={{name, path, schema, root, value: shown, required, disabled, onChange}} />
      {!required && <Button variant="ghost" disabled={disabled} onClick={() => onChange(undefined)}>移除配置</Button>}</>}
  </div>;
  if (schema.type === "array" && schema.items) {
    const list = Array.isArray(shown) ? shown : [];
    const item = resolveSchema(schema.items, root);
    return <div className="schema-field schema-complex">{head}{info}
      {list.map((entry, index) => <div className="schema-row" key={index}>
        <SchemaField name={"第 " + (index + 1) + " 项"} path={path + "." + index} schema={item} root={root} value={entry}
          required disabled={disabled} onChange={(next) => onChange(list.map((v, i) => i === index ? next : v))} />
        <Button variant="ghost" disabled={disabled} onClick={() => onChange(list.filter((_, i) => i !== index))} aria-label={"移除第 " + (index + 1) + " 项"}>移除</Button>
      </div>)}
      <Button id={id} disabled={disabled || typeof schema.maxItems === "number" && list.length >= schema.maxItems} onClick={() => onChange([...list, newItem(item, root)])}>＋ 添加一项</Button>
    </div>;
  }
  if (schema.type === "object" && schema.additionalProperties && !schema.properties) {
    const map = isObject(shown) ? shown : {};
    const item = typeof schema.additionalProperties === "object" ? resolveSchema(schema.additionalProperties, root) : { type: "string" as const };
    return <div className="schema-field schema-complex">{head}{info}
      {Object.entries(map).map(([key, entry]) => <div className="schema-row schema-map-row" key={key}>
        <MapKey name={key} disabled={disabled} onRename={(next) => {
          if (next !== key && (!validMapKey(next) || Object.hasOwn(map, next))) return false;
          onChange(Object.fromEntries(Object.entries(map).map(([old, v]) => [old === key ? next : old, v]))); return true;
        }} />
        <SchemaField name="值" path={path + "." + key} schema={item} root={root} value={entry} required={false} disabled={disabled}
          onChange={(next) => onChange(entriesChanged(map, key, next ?? ""))} />
        <Button variant="ghost" disabled={disabled} aria-label={"移除 " + key} onClick={() => onChange(entriesChanged(map, key, undefined))}>移除</Button>
      </div>)}
      <Button id={id} disabled={disabled} onClick={() => { let key = "field", i = 1; while(Object.hasOwn(map, key)) key = "field" + i++; onChange(entriesChanged(map, key, newItem(item, root))); }}>＋ 添加键值项</Button>
    </div>;
  }
  if (schema.type === "boolean") return <label className="schema-switch" htmlFor={id}>
    <span><strong>{label}</strong>{description && <small>{description}</small>}</span>
    <input id={id} type="checkbox" checked={Boolean(shown)} disabled={disabled} onChange={(event) => onChange(event.currentTarget.checked)} />
  </label>;
  if (schema.enum) return <div className="schema-field">{head}
    <select id={id} aria-invalid={invalid} value={String(shown ?? "")} disabled={disabled}
      onChange={(event) => onChange(schema.enum!.find((entry) => String(entry) === event.currentTarget.value))}>
      <option value="">请选择</option>{schema.enum.map((entry) => <option key={String(entry)} value={String(entry)}>{enumLabel(entry)}</option>)}
    </select>{info}</div>;
  if (schema.type === "object" || schema.type === "array") return <div className="schema-field schema-complex">{head}
    <textarea id={id} rows={4} spellCheck={false} value={typeof shown === "string" ? shown : JSON.stringify(shown ?? (schema.type === "array" ? [] : {}), null, 2)}
      disabled={disabled} aria-invalid={invalid} onChange={(event) => {try {onChange(JSON.parse(event.currentTarget.value));} catch {onChange(event.currentTarget.value);}}} />
    {info}</div>;
  const numeric = schema.type === "integer" || schema.type === "number";
  const template = schema["x-wepush-variable"] === true, language = schema["x-wepush-code-language"];
  const asText = String(shown ?? "");
  return <div className={"schema-field" + (language || template ? " schema-complex" : "")}>{head}
    {language || template ? <textarea id={id} rows={language ? 5 : 2} aria-invalid={invalid} spellCheck={false} value={asText} disabled={disabled}
      onChange={(event) => onChange(event.currentTarget.value || (required ? "" : undefined))} /> :
      <input id={id} type={numeric ? "number" : schema.format === "password" ? "password" : "text"} value={typeof shown === "number" && !Number.isFinite(shown) ? "" : asText}
        disabled={disabled} aria-invalid={invalid} min={typeof schema.minimum === "number" ? schema.minimum : undefined} max={typeof schema.maximum === "number" ? schema.maximum : undefined}
        step={schema.type === "integer" ? 1 : numeric ? "any" : undefined}
        onChange={(event) => onChange(numeric ? (event.currentTarget.value === "" ? undefined : event.currentTarget.valueAsNumber) : event.currentTarget.value || (required ? "" : undefined))} />}
    {info}{template && <VariablePreview text={asText} jsonEscape={language === "json"} disabled={disabled} />}
  </div>;
}
function NestedFields({ props }: {props: SchemaFieldProps}) {
  const { schema, root, path, value, disabled, onChange } = props;
  const object = isObject(value) ? value : {};
  return <div className="schema-nested">{Object.entries(schema.properties ?? {}).map(([name, property]) => <SchemaField key={name} name={name}
    schema={resolveSchema(property, root)} root={root} path={path + "." + name} value={object[name]} disabled={disabled}
    required={schema.required?.includes(name) ?? false} onChange={(next) => onChange(entriesChanged(object, name, next))} />)}</div>;
}
function newItem(schema: JsonSchema, root: JsonSchema): unknown {
  return defaultForSchema(schema, root, true) ?? (schema.type === "integer" || schema.type === "number" ? schema.minimum ?? 0 : schema.type === "boolean" ? false : schema.type === "object" ? {} : schema.type === "array" ? [] : "");
}
function MapKey({name, disabled, onRename}: {name: string; disabled: boolean; onRename: (name: string) => boolean}) {
  const [key, setKey] = useState(name), [error, setError] = useState(false);
  const commit = () => { if (onRename(key)) setError(false); else { setError(true); setKey(name); } };
  return <label className="schema-field"><span>键名</span><input value={key} disabled={disabled} onChange={(event) => {setKey(event.currentTarget.value); setError(false);}}
    onBlur={commit} onKeyDown={(event) => {if (event.key === "Enter") {event.preventDefault(); event.currentTarget.blur();}}}/>{error && <small className="schema-field__error">键名为空、重复或不允许</small>}</label>;
}
function VariablePreview({ text, jsonEscape, disabled }: {text: string; jsonEscape: boolean; disabled: boolean}) {
  const [samples, setSamples] = useState<Record<string, string>>({}), variables = templateVariables(text);
  const [open, setOpen] = useState(false);
  const preview = previewTemplate(text, samples, jsonEscape);
  if (!variables.length) return <small className="schema-field__description">使用 {"{{字段名}}"} 引用受众字段。</small>;
  return <details className="schema-variable-preview" open={open} onToggle={(event) => setOpen(event.currentTarget.open)}>
    <summary>变量预览（{variables.length} 项，仅本地示例）</summary>
    {variables.map((name) => <label key={name} className="schema-field"><span>{name}</span><input placeholder="输入示例值" value={Object.hasOwn(samples,name) ? samples[name] : ""}
      disabled={disabled} onChange={(event) => setSamples(entriesChanged(samples, name, event.currentTarget.value) as Record<string,string>)}/></label>)}
    <pre>{preview}</pre><small>示例仅用于本地预览，不会被保存或发送；正式渲染使用实际受众字段并由服务端校验。</small>
  </details>;
}
