import { describe, expect, it } from "vitest";

import { defaultsForSchema } from "./index";

describe("defaultsForSchema", () => {
  it("returns defensive copies of declared defaults", () => {
    const schema = {
      type: "object" as const,
      properties: {
        timeout: { type: "string" as const, default: "PT5S" },
        headers: { type: "object" as const, default: { "X-App": "WePush" } },
        requiredWithoutDefault: { type: "string" as const },
      },
    };

    const first = defaultsForSchema(schema);
    (first.headers as Record<string, string>)["X-App"] = "changed";

    expect(defaultsForSchema(schema)).toEqual({ timeout: "PT5S", headers: { "X-App": "WePush" } });
  });

  it("resolves local definitions and builds nested provider examples", () => {
    const schema = {
      type: "object" as const,
      properties: { secret: { $ref: "#/$defs/secretRef" } },
      $defs: {
        secretRef: {
          type: "object" as const,
          properties: {
            namespace: { type: "string" as const, default: "smtp" },
            name: { type: "string" as const },
            version: { type: "string" as const, default: "v1" },
          },
        },
      },
    };

    expect(defaultsForSchema(schema)).toEqual({ secret: { namespace: "smtp", version: "v1" } });
  });
});

import { validateSchema, previewTemplate, templateVariables } from "./index";
import type { JsonSchema } from "./index";

describe("P1 nested provider configuration", () => {
  const secret:JsonSchema={type:"object",required:["name","namespace"],properties:{name:{type:"string",minLength:1},namespace:{type:"string",default:"smtp"}}};
  const schema:JsonSchema={type:"object",additionalProperties:false,required:["address","port","password"],properties:{
    address:{type:"string",format:"uri",pattern:"^https?://"},
    port:{type:"integer",minimum:1,maximum:65535,default:587},
    password:{$ref:"#/$defs/secret"},
    optionalPassword:{$ref:"#/$defs/secret"},
    cc:{type:"array",items:{type:"string",format:"email"},uniqueItems:true},
    auth:{oneOf:[{type:"object",required:["type"],properties:{type:{const:"NONE"}},additionalProperties:false},
      {type:"object",required:["type","secret"],properties:{type:{const:"BEARER"},secret:{$ref:"#/$defs/secret"}},additionalProperties:false}]},
  },$defs:{secret}};
  it("only initializes required incomplete secrets and validates recursive fields / unions",()=>{
    const defaults=defaultsForSchema(schema);
    expect(defaults).toEqual({port:587,password:{namespace:"smtp"}});
    expect(validateSchema(schema,defaults).map(issue=>issue.path)).toContain("password.name");
    expect(validateSchema(schema,{...defaults,address:"bad",port:70000,password:{namespace:"smtp",name:"secret"},cc:["bad","bad"]}).map(i=>i.path)).toEqual(expect.arrayContaining(["address","port","cc"]));
    const valid={...defaults,address:"https://example.test",password:{namespace:"smtp",name:"secret"},cc:["qa@example.test"],auth:{type:"NONE"}};
    expect(validateSchema(schema,valid)).toEqual([]);
    expect(validateSchema(schema,{...valid,auth:{type:"BEARER"}})).not.toEqual([]);
    expect(validateSchema(schema,{...valid,auth:{type:"BEARER",secret:{namespace:"qa",name:"token"}}})).toEqual([]);
  });
  it("renders only declared variable names and escapes JSON string content without HTML execution",()=>{
    const text='{"body":"hello {{name}} {{missing}} {{name}}"}';
    expect(templateVariables(text)).toEqual(["name","missing"]);
    const rendered=previewTemplate(text,{name:'"x\\n<script>'},true);
    expect(JSON.parse(rendered)).toEqual({body:'hello "x\\n<script> {{missing}} "x\\n<script>'});
    expect(previewTemplate("{{constructor}} / {{__proto__}}",{})).toBe("{{constructor}} / {{__proto__}}");
  });
  it("supports anyOf required groups and rejects extra map keys",()=>{
    const schema:JsonSchema={type:"object",properties:{text:{type:"string"},html:{type:"string"},headers:{type:"object",additionalProperties:{type:"string"}}},anyOf:[{required:["text"]},{required:["html"]}]};
    expect(validateSchema(schema,{})).not.toEqual([]);
    expect(validateSchema(schema,{text:"hello",headers:{"Authorization":123}}).map(i=>i.path)).toContain("headers.Authorization");
    expect(validateSchema(schema,{html:"<b>hello</b>"})).toEqual([]);
  });
});
