import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { mayDebug, parseApiContract, redactedCurl, validDebugPath } from "../src/api-contract";

describe("API documentation contract", () => {
  const document = readFileSync(new URL("../../../../service/service-api/src/main/resources/openapi/openapi.yaml", import.meta.url), "utf8");
  const endpoints = parseApiContract(document);
  it("discovers the actual Service contract and excludes component schemas", () => {
    expect(endpoints.length).toBeGreaterThan(60);
    expect(endpoints.find((item) => item.path.endsWith("/runs/{runId}/items") && item.method === "GET")).toMatchObject({ group: "Runs" });
    expect(endpoints.some((item) => item.path.startsWith("/internal/agent/v1") && item.group === "Agent Internal")).toBe(true);
    expect(endpoints.every((item) => item.path.startsWith("/api/v1/") || item.path.startsWith("/internal/agent/v1/"))).toBe(true);
  });
  it("rejects unsafe paths and does not evaluate components, methods, aliases or arbitrary YAML", () => {
    const malicious = `paths:\n  /api/v1/../bad:\n    get:\n      operationId: bad\n  //example.invalid:\n    get:\n  /api/v1/okay:\n    get:\n      operationId: getOkay\n      responses:\n        get:\n  /api/v1/unsafe:\n    trace:\ncomponents:\n  /api/v1/hidden:\n    get:`;
    expect(parseApiContract(malicious)).toMatchObject([{ path: "/api/v1/okay", method: "GET" }]);
  });
  it("keeps debugging scoped to selected route and workspace", () => {
    const endpoint = endpoints.find((item) => item.path.endsWith("/runs/{runId}/items") && item.method === "GET")!;
    expect(validDebugPath(endpoint, "ws_blue", "/api/v1/workspaces/ws_blue/runs/run-7/items?limit=20")).toBe(true);
    for (const path of ["/api/v1/workspaces/ws_default/runs/run-7/items", "/api/v1/workspaces/ws_blue/runs/../items", "/api/v1/workspaces/ws_blue/runs/%2e%2e/items", "/api/v1/workspaces/ws_blue/runs/run-7/items?token=secret", "//example.invalid/api/v1/workspaces/ws_blue/runs/run-7/items", "/api/v1/workspaces/ws_blue/runs/run-7/events"]) expect(validDebugPath(endpoint, "ws_blue", path)).toBe(false);
    for (const item of endpoints.filter((item) => item.method !== "GET" || item.path.startsWith("/internal/") || item.path.includes("/secrets/"))) expect(mayDebug(item)).toBe(false);
  });
  it("redacts all body, IDs, token and base URL credentials rather than copying input", () => {
    const endpoint = endpoints.find((item) => item.path.endsWith("/jobs/{jobId}/runs") && item.method === "POST")!;
    const curl = redactedCurl(endpoint, "ws_blue", "https://username:my-secret@example.invalid/api?token=secret");
    expect(curl).toContain("YOUR_API_TOKEN"); expect(curl).toContain("REDACTED_BODY"); expect(curl).toContain("ws_blue/jobs/{jobId}/runs");
    expect(curl).not.toContain("my-secret"); expect(curl).not.toContain("token=secret");
  });
});
