import { afterEach, describe, expect, it, vi } from "vitest";

import { ApiError, WePushClient } from "./index";

describe("WePushClient", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("decodes SSE split CRLF, deduplicates replay, and preserves whitespace", async () => {
    const chunks = ["id: 8\r", "\nevent: PROGRESS\r\ndata:  payload\r", "\n\r\nid: 8\ndata: duplicate\n\n",
      "id: 9\nevent: RUN_FINALIZED\ndata: done\n\n", "id: 10\ndata: unfinished"];
    const body = new ReadableStream({ start(controller) {
      chunks.forEach(chunk => controller.enqueue(new TextEncoder().encode(chunk)));
      controller.close();
    } });
    const fetchMock = vi.fn().mockResolvedValue(new Response(body, { headers: { "Content-Type": "text/event-stream" } }));
    vi.stubGlobal("fetch", fetchMock);
    const receive = vi.fn();
    const client = new WePushClient("http://localhost:18990");
    expect(await client.streamRunEvents("run", "7", receive, "workspace")).toBe("9");
    expect(receive.mock.calls).toEqual([[{ id: "8", type: "PROGRESS", data: " payload" }],
      [{ id: "9", type: "RUN_FINALIZED", data: "done" }]]);
    expect(fetchMock).toHaveBeenCalledWith(expect.any(String), expect.objectContaining({ headers: expect.objectContaining({ "Last-Event-ID": "7" }) }));
  });

  it("delegates native requests without passing renderer-held credentials and preserves scope", async () => {
    const transport = vi.fn().mockResolvedValue(new Response(JSON.stringify({product:"WePush Next",version:"1.8.0",mode:"standalone"})));
    const client = new WePushClient("https://fixture.invalid","renderer-secret",transport);
    client.setToken("unexpected-local-secret");
    await client.systemInfo();
    expect(transport).toHaveBeenCalledWith("https://fixture.invalid/api/v1/system/info", expect.objectContaining({headers:{Accept:"application/json"}}));
    await expect(client.debugGet("https://wrong.invalid/api/v1/system/info")).rejects.toThrow("Cross-origin");
    expect(transport).toHaveBeenCalledTimes(1);
  });

  it("parses native SSE events across CRLF and multibyte chunk boundaries", async () => {
    const bytes = new TextEncoder().encode("id: 17\r\nevent: item\r\ndata: 合成样本\r\n\r\n");
    const stream = new ReadableStream({start(controller){
      for(let i=0;i<bytes.length;i++)controller.enqueue(bytes.slice(i,i+1));
      controller.close();
    }});
    const transport = vi.fn().mockResolvedValue(new Response(stream,{headers:{"Content-Type":"text/event-stream"}}));
    const client = new WePushClient("https://fixture.invalid","",transport);
    const receive=vi.fn();
    expect(await client.streamRunEvents("run_1","16",receive,"ws_fixture")).toBe("17");
    expect(receive).toHaveBeenCalledWith({id:"17",type:"item",data:"合成样本"});
    expect(transport).toHaveBeenCalledWith("https://fixture.invalid/api/v1/workspaces/ws_fixture/runs/run_1/events",expect.objectContaining({headers:{Accept:"text/event-stream","Last-Event-ID":"16"}}));
  });
  it("normalizes the base URL and reads system information", async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ product: "WePush Next", version: "0.1.0", mode: "standalone", serverTime: "now" })),
    );
    vi.stubGlobal("fetch", fetchMock);

    const result = await new WePushClient("http://localhost:18990/").systemInfo();

    expect(result.product).toBe("WePush Next");
    expect(fetchMock).toHaveBeenCalledWith(
      "http://localhost:18990/api/v1/system/info",
      expect.objectContaining({ headers: { Accept: "application/json" } }),
    );
  });

  it("routes packaged Desktop requests to the local Service", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({
      product: "WePush Next", version: "0.1.0", mode: "standalone", serverTime: "now",
    })));
    vi.stubGlobal("window", { location: { protocol: "wepush:" } });
    vi.stubGlobal("fetch", fetchMock);

    await new WePushClient().systemInfo();

    expect(fetchMock).toHaveBeenCalledWith(
      "http://127.0.0.1:18990/api/v1/system/info",
      expect.any(Object),
    );
  });

  it("negotiates JSON Schema without changing other JSON requests", async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(new Response('{"type":"object"}', {
      headers: { "Content-Type": "application/schema+json" },
    })).mockResolvedValueOnce(new Response('[]'));
    vi.stubGlobal("fetch", fetchMock);
    const client = new WePushClient("http://127.0.0.1:18990", "token");
    const path = "/api/v1/providers/wepush.http/versions/0.1.0/schemas/account";
    expect(await client.providerSchema(path)).toEqual({ type: "object" });
    expect(fetchMock).toHaveBeenNthCalledWith(1, "http://127.0.0.1:18990" + path,
      expect.objectContaining({ headers: { Accept: "application/schema+json", Authorization: "Bearer token" } }));
    await client.providers();
    expect(fetchMock).toHaveBeenNthCalledWith(2, "http://127.0.0.1:18990/api/v1/providers",
      expect.objectContaining({ headers: { Accept: "application/json", Authorization: "Bearer token" } }));
  });

  it("preserves the error response for diagnostics", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response("not found", { status: 404 })));

    const error = await new WePushClient().providers().catch((caught: unknown) => caught);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 404, responseBody: "not found" });
  });

  it("never sends the bearer token to a cross-origin debug URL", async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal("fetch", fetchMock);

    const error = await new WePushClient("http://127.0.0.1:18990", "secret-token")
      .debugRequest("https://example.invalid/collect")
      .catch((caught: unknown) => caught);

    expect(error).toBeInstanceOf(Error);
    expect(String(error)).toContain("Cross-origin");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("sends idempotent run creation with the required header", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({ id: "run_1" }), { status: 202 }));
    vi.stubGlobal("fetch", fetchMock);

    const result = await new WePushClient("http://localhost:18990")
      .createRun("job_1", { dryRun: true }, "manual-1");

    expect(result.id).toBe("run_1");
    expect(fetchMock).toHaveBeenCalledWith(
      "http://localhost:18990/api/v1/workspaces/ws_default/jobs/job_1/runs",
      expect.objectContaining({
        method: "POST",
        headers: expect.objectContaining({ "Idempotency-Key": "manual-1" }),
      }),
    );
  });

  it("pages run item results with a cursor", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({
      items: [{ runId: "run_1", itemId: "alice", state: "SUCCEEDED" }],
      page: { nextCursor: "next.abc", hasMore: true },
    })));
    vi.stubGlobal("fetch", fetchMock);

    const result = await new WePushClient("http://localhost:18990")
      .runItems("run_1", "cursor.abc", 25);

    expect(result.items[0]?.itemId).toBe("alice");
    expect(fetchMock).toHaveBeenCalledWith(
      "http://localhost:18990/api/v1/workspaces/ws_default/runs/run_1/items?limit=25&cursor=cursor.abc",
      expect.objectContaining({ headers: { Accept: "application/json" } }),
    );
  });

  it("submits idempotent live run commands", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({
      commandId: "cmd_1", status: "ACCEPTED", code: "RUN_PAUSED",
    }), { status: 202 }));
    vi.stubGlobal("fetch", fetchMock);

    const result = await new WePushClient("http://localhost:18990")
      .pauseRun("run_1", "pause-1");

    expect(result.code).toBe("RUN_PAUSED");
    expect(fetchMock).toHaveBeenCalledWith(
      "http://localhost:18990/api/v1/workspaces/ws_default/runs/run_1/commands/pause",
      expect.objectContaining({
        method: "POST",
        headers: expect.objectContaining({ "Idempotency-Key": "pause-1" }),
      }),
    );
  });

  it("creates and downloads result exports with authentication", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify({
        id: "artifact_1", type: "RUN_RESULTS_CSV", state: "READY",
      }), { status: 201 }))
      .mockResolvedValueOnce(new Response("item,state\nalice,SUCCEEDED\n", {
        headers: { "Content-Type": "text/csv" },
      }));
    vi.stubGlobal("fetch", fetchMock);

    const client = new WePushClient("http://localhost:18990/", "secret-token");
    const artifact = await client.createResultExport("run_1");
    const download = await client.downloadArtifact(artifact.id);

    expect(artifact.id).toBe("artifact_1");
    expect(await download.text()).toBe("item,state\nalice,SUCCEEDED\n");
    expect(fetchMock).toHaveBeenCalledWith(
      "http://localhost:18990/api/v1/workspaces/ws_default/runs/run_1/artifacts/result-export",
      expect.objectContaining({
        method: "POST",
        body: "{}",
        headers: expect.objectContaining({ Authorization: "Bearer secret-token" }),
      }),
    );
    expect(fetchMock).toHaveBeenLastCalledWith(
      "http://localhost:18990/api/v1/workspaces/ws_default/artifacts/artifact_1/content",
      expect.objectContaining({
        headers: {
          Accept: "application/octet-stream",
          Authorization: "Bearer secret-token",
        },
      }),
    );
  });
  it("uploads only the selected Classic backup to the selected workspace with an authenticated preview and commit", async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({sha256:"sha", fingerprint:"fp", entries:[], readyCount:1, skippedCount:0, duplicateCount:0})))
      .mockResolvedValueOnce(new Response(JSON.stringify({imported:1, accounts:1, messages:0, audiences:0})))
      .mockResolvedValueOnce(new Response("stale preview", {status:409}));
    vi.stubGlobal("fetch", fetchMock);
    const file = new File(["synthetic backup"], "WePush.db");
    const client = new WePushClient("http://localhost:18990", "fixture-token");
    const preview = await client.previewClassicMigration(file, "ws_fixture");
    expect(preview.fingerprint).toBe("fp");
    expect(await client.commitClassicMigration(file, preview.fingerprint, "ws_fixture")).toMatchObject({imported:1});
    expect(fetchMock).toHaveBeenNthCalledWith(1, "http://localhost:18990/api/v1/workspaces/ws_fixture/classic-migration/preview",
      expect.objectContaining({ method:"POST", body:file, headers:{Accept:"application/json", "Content-Type":"application/octet-stream", Authorization:"Bearer fixture-token"} }));
    expect(fetchMock).toHaveBeenNthCalledWith(2, "http://localhost:18990/api/v1/workspaces/ws_fixture/classic-migration/commit?fingerprint=fp&backupConfirmed=true",
      expect.objectContaining({method:"POST", body:file}));
    await expect(client.commitClassicMigration(file, preview.fingerprint, "ws_fixture")).rejects.toMatchObject({status:409});
  });

  it("sends sensitive management uploads only to HTTPS or loopback and rejects redirects", async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(new Response('{"configured":true}'));
    vi.stubGlobal("fetch", fetchMock);
    const insecure = new WePushClient("http://example.invalid", "fixture-token");
    await expect(insecure.previewClassicMigration(new File(["fixture"], "classic.db"))).rejects.toThrow("HTTPS or a loopback");
    await expect(insecure.replaceSecretSecure("accounts", "fixture", "v1", "test-only")).rejects.toThrow("HTTPS or a loopback");
    expect(fetchMock).not.toHaveBeenCalled();
    const secure = new WePushClient("https://example.invalid", "fixture-token");
    const result = await secure.replaceSecretSecure("accounts", "fixture", "v1", "test-only");
    expect(result.configured).toBe(true);
    expect(fetchMock).toHaveBeenCalledWith("https://example.invalid/api/v1/workspaces/ws_default/secrets/accounts/fixture/versions/v1",
      expect.objectContaining({method:"PUT", redirect:"error", headers:expect.objectContaining({Authorization:"Bearer fixture-token"}), body:'{"value":"test-only"}'}));
  });

});
