import test from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, mkdir, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createServer } from "node:net";
import { PortableService, portableEnvironment, portOccupied, supportsPortableStdin, portableRootProblem } from "../src/main/portable-service.ts";

test("isolates user data and strips inherited service config", () => {
  const before = process.env.WEPUSH_BOOTSTRAP_TOKEN;
  process.env.WEPUSH_BOOTSTRAP_TOKEN = "should-not-inherit";
  try {
    const env = portableEnvironment("/test-root");
    assert.equal(env.WEPUSH_BIND_ADDRESS, "127.0.0.1");
    assert.equal(env.WEPUSH_MODE, "standalone");
    assert.equal(env.WEPUSH_DATABASE_PATH, join("/test-root", "wepush-next.db"));
    assert.equal(env.WEPUSH_BOOTSTRAP_TOKEN, undefined);
    assert.equal(env.WEPUSH_PORTABLE_CONTROL_STDIN, undefined);
    assert.equal(portableEnvironment("/test-root", undefined, true).WEPUSH_PORTABLE_CONTROL_STDIN, "true");
  } finally {
    if (before === undefined) delete process.env.WEPUSH_BOOTSTRAP_TOKEN;
    else process.env.WEPUSH_BOOTSTRAP_TOKEN = before;
  }
});

test("rejects incomplete package and saves a valid explicit selection", async () => {
  const dir = await mkdtemp(join(tmpdir(), "wepush-portable-test-"));
  try {
    const service = new PortableService(join(dir, "user"), join(dir, "bundled"));
    assert.equal((await service.status()).available, false);
    assert.equal((await service.start()).ok, false);
    assert.equal((await service.selectRoot(dir)).ok, false);
    const release = join(dir, "release");
    await mkdir(join(release, "lib"), { recursive: true });
    await writeFile(join(release, "lib", "wepush-next-service.jar"), "");
    assert.match(await portableRootProblem(release, "win32"), /安全关停/);
    assert.equal(await portableRootProblem(release, "linux"), undefined);
    assert.equal(await supportsPortableStdin(release), false);
    await writeFile(join(release, "portable-control-stdin.version"), "1\n");
    assert.equal(await supportsPortableStdin(release), true);
    assert.equal(await portableRootProblem(release, "win32"), undefined);
    assert.equal((await service.selectRoot(release)).ok, true);
    assert.equal((await service.status()).root, release);
    assert.equal((await new PortableService(join(dir, "user"), join(dir, "bundled")).status()).available, true);
  } finally { await rm(dir, { recursive: true, force: true }); }
});

test("does not treat an occupied port as free", async () => {
  const server = createServer();
  await new Promise((done) => server.listen(0, "127.0.0.1", done));
  const port = server.address().port;
  try { assert.equal(await portOccupied(port), true); }
  finally { await new Promise((done) => server.close(done)); }
  assert.equal(await portOccupied(port), false);
});
