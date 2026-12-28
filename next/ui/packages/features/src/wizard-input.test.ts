import { describe, expect, it } from "vitest";
import { parseWizardRows, renderTemplateSample, templateVariables } from "./wizard-input";
import { previewSchedule, formatScheduledTime } from "./schedule-preview";

describe("wizard local previews", () => {
  it("preserves quoted delimiters, embedded newlines, and leading zeros", () => {
    expect(parseWizardRows('email,name,id\r\n"one@example.invalid","张,三",001\r\n"two@example.invalid","行\n二",002', ","))
      .toEqual([["email","name","id"],["one@example.invalid","张,三","001"],["two@example.invalid","行\n二","002"]]);
    expect(() => parseWizardRows('a,"not closed', ",")).toThrow();
    expect(() => parseWizardRows("x\n".repeat(5002), "\t")).toThrow();
  });
  it("only recognizes supported template syntax and does not expand replacement content recursively", () => {
    const content = {subject: "Hello {{name}} {{customer.id}}", nested: ["{{name}}", "{{ missing }}", "{{x}}"]};
    expect(templateVariables(content)).toEqual(["customer.id","name","x"]);
    expect(renderTemplateSample(content,{name:"{{x}}","customer.id":"001",x:"sample"})).toEqual({subject:"Hello {{x}} 001",nested:["{{x}}","{{ missing }}","sample"]});
  });
  it("previews explicit timezone and common weekly times, rejects invalid zones, defers complex syntax", () => {
    const now = new Date("2026-12-28T00:00:00Z");
    expect(previewSchedule("0 0 9 * * *","Asia/Shanghai",now).times[0]?.toISOString()).toBe("2026-12-28T01:00:00.000Z");
    expect(previewSchedule("0 0 9 * * MON","Asia/Shanghai",now).times[1]?.toISOString()).toBe("2027-01-04T01:00:00.000Z");
    expect(previewSchedule("0 0 9 * * *","not/zone",now).validZone).toBe(false);
    expect(previewSchedule("0 */5 * * * *","UTC",now).supported).toBe(false);
    expect(formatScheduledTime("2026-12-28T01:00:00Z","Asia/Shanghai")).toContain("09:00:00");
  });
  it("skips nonexistent spring-forward time in the estimate", () => {
    const now = new Date("2026-03-08T00:00:00Z");
    expect(previewSchedule("0 30 2 * * *","America/New_York",now).times[0]?.toISOString()).toBe("2026-03-09T06:30:00.000Z");
  });
});
