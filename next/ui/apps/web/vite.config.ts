import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";
import { execFile } from "node:child_process";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { promisify } from "node:util";

const serviceTarget = process.env.WEPUSH_SERVICE_URL ?? "http://127.0.0.1:18990";
const aiRoot = fileURLToPath(new URL("../../packages/ai-integration/", import.meta.url));
const aiBundle = new URL("../../packages/ai-integration/dist/wepush-ai.mjs", import.meta.url);
// Reuse the Classic source of truth in both dev and production; no divergent copy of the brand.
const brandFiles = [
  { name: "brand/wepush-logo.png", path: "../../../../src/main/resources/icon/logo-128.png", mime: "image/png" },
  { name: "favicon.ico", path: "../../../../icons/web/favicon.ico", mime: "image/x-icon" },
  { name: "brand/apple-touch-icon.png", path: "../../../../icons/web/apple-touch-icon.png", mime: "image/png" },
  { name: "brand/icon-192.png", path: "../../../../icons/web/icon-192.png", mime: "image/png" },
  { name: "brand/icon-512.png", path: "../../../../icons/web/icon-512.png", mime: "image/png" },
];

export default defineConfig({
  plugins: [react(), tailwindcss(), {
    name: "wepush-classic-brand",
    async generateBundle() {
      for (const asset of brandFiles) this.emitFile({
        type: "asset", fileName: asset.name, source: await readFile(new URL(asset.path, import.meta.url)),
      });
    },
    configureServer(server) {
      for (const asset of brandFiles) {
        server.middlewares.use("/" + asset.name, async (_request, response, next) => {
          try { response.setHeader("Content-Type", asset.mime); response.end(await readFile(new URL(asset.path, import.meta.url))); }
          catch (error) { next(error); }
        });
      }
    },
  }, {
    name: "wepush-ai-installer",
    async buildStart() { await promisify(execFile)(process.execPath, ["build.mjs"], { cwd: aiRoot }); },
    async generateBundle() { this.emitFile({ type: "asset", fileName: "ai/wepush-ai.mjs", source: await readFile(aiBundle) }); },
    configureServer(server) {
      server.middlewares.use("/ai/wepush-ai.mjs", async (_request, response, next) => {
        try { response.setHeader("Content-Type", "text/javascript; charset=utf-8"); response.end(await readFile(aiBundle)); }
        catch (error) { next(error); }
      });
    },
  }],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      "/api": serviceTarget,
      "/actuator": serviceTarget,
      "/openapi.yaml": serviceTarget,
    },
  },
  build: {
    target: "es2022",
    sourcemap: true,
  },
});
