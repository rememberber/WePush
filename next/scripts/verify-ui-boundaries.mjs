// No dependencies or build output required: guard the architectural boundaries
// in release validation even when only the Java distribution is being built.
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { join } from "node:path";

const root = fileURLToPath(new URL("../ui/packages/features/src/", import.meta.url));
const entrypoint = "index.tsx";
const files = readdirSync(root).filter(file => /\.tsx?$/.test(file));
if (!files.includes(entrypoint)) throw new Error("Missing UI composition root");
const violations = [];
for (const file of files) {
  const contents = readFileSync(join(root, file), "utf8");
  const lines = contents.trimEnd().split(/\r?\n/).length;
  const maximum = file === entrypoint ? 300 : 600;
  if (lines > maximum) violations.push(file + ": " + lines + " lines exceeds " + maximum + "; split the feature");
  // The composition root imports pages, never the reverse.
  if (file !== entrypoint && /(?:from\s*|import\s*\(\s*)["'](?:\.\/index(?:\.tsx?)?|@wepush-next\/features)["']/.test(contents)) {
    violations.push(file + ": must not import the composition root");
  }
}
if (violations.length) {
  console.error(violations.join("\n"));
  process.exit(1);
}
console.log("UI component boundaries verified (" + files.length + " modules)");
