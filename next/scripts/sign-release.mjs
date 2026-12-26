// Node 24+; uses the existing official release-only Ed25519 secret with a distinct signing domain.
import { createPrivateKey, createPublicKey, sign } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { RELEASE_SIGNING_PUBLIC_KEY, RELEASE_SIGNING_KEY_ID, RELEASE_METADATA_FILE, RELEASE_SIGNATURE_FILE,
  metadataSignatureInput, releaseMetadata, verifyReleaseMetadata } from "../ui/apps/desktop/src/main/release-trust.ts";

const [directory, tag, commit] = process.argv.slice(2);
if (!directory || !tag || !commit) throw new Error("Usage: node sign-release.mjs directory next-vVERSION COMMIT");
if (process.env.WEPUSH_PLUGIN_SIGNING_KEY_ID !== RELEASE_SIGNING_KEY_ID) throw new Error("Configured key ID does not match pinned trust anchor");
const privateKey = createPrivateKey({ key: Buffer.from(process.env.WEPUSH_PLUGIN_SIGNING_KEY_PKCS8_BASE64 || "", "base64"),
  format: "der", type: "pkcs8" });
if (privateKey.asymmetricKeyType !== "ed25519" ||
    createPublicKey(privateKey).export({ format: "der", type: "spki" }).toString("base64") !== RELEASE_SIGNING_PUBLIC_KEY)
  throw new Error("Configured signing key does not match pinned trust anchor; perform reviewed rotation first");
const checksums = await readFile(join(directory, "SHA256SUMS"));
const metadata = releaseMetadata(tag, commit, checksums);
const signature = sign(null, metadataSignatureInput(metadata), privateKey);
verifyReleaseMetadata(metadata, signature, checksums, tag);
await writeFile(join(directory, RELEASE_METADATA_FILE), metadata, { flag: "wx" });
await writeFile(join(directory, RELEASE_SIGNATURE_FILE), signature, { flag: "wx" });
console.log("Verified signed release metadata for " + tag);
