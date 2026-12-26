// Run from an independently trusted source checkout for the expected release.
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { RELEASE_METADATA_FILE, RELEASE_SIGNATURE_FILE, verifyReleaseMetadata } from "../ui/apps/desktop/src/main/release-trust.ts";
const [directory, tag] = process.argv.slice(2);
if (!directory || !tag) throw new Error("Usage: node verify-release-signature.mjs DIRECTORY next-vVERSION");
const [metadata, signature, checksums] = await Promise.all([
  readFile(join(directory, RELEASE_METADATA_FILE)), readFile(join(directory, RELEASE_SIGNATURE_FILE)), readFile(join(directory, "SHA256SUMS"))
]);
verifyReleaseMetadata(metadata, signature, checksums, tag);
console.log("Signature and checksum manifest verified for " + tag + "; now verify artifact SHA-256 against SHA256SUMS");
