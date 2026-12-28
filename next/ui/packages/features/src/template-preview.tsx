import { useMemo, useState } from "react";
import { renderTemplateSample, templateVariables } from "./wizard-input";

export function TemplatePreview({ content, sample }: { content: Record<string, unknown>; sample?: Record<string, unknown> }) {
  const variables = useMemo(() => templateVariables(content), [content]);
  const [values, setValues] = useState<Record<string, string>>({});
  if (!variables.length) return <p className="api-description">未检测到双花括号模板变量。</p>;
  const synthetic = Object.fromEntries(variables.map(key => [key, Object.hasOwn(values, key) ? values[key] : `示例-${key}`]));
  const missing = variables.filter(key => sample && !Object.hasOwn(sample, key));
  return <details className="template-preview"><summary>模板变量预览 · {variables.length} 个</summary>
    <p className="api-description">本地文本替换示意，不发送消息，也不是渠道渲染或 JSON 转义验证；以 Dry Run 为准。</p>
    {!sample ? variables.map(key => <label className="simple-field" key={key}><span>{key}</span><input aria-label={`示例变量 ${key}`} maxLength={1000} value={synthetic[key]} onChange={event => setValues(current => ({...current, [key]: event.target.value}))} /></label>) : null}
    {missing.length ? <p className="inline-error">首条受众缺少变量：{missing.join("、")}</p> : null}
    <pre className="wizard-content-preview">{JSON.stringify(renderTemplateSample(content, sample ?? synthetic), null, 2).slice(0, 32_000)}</pre>
  </details>;
}
