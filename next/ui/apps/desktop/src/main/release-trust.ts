// Trust anchor independently pinned from the officially released 1.5.0 plugin
// signing public key (asset SHA-256 9e9824aaf1408c2bc749e2b8fb34b4241381049d2e3c82866ae4594203a58121).
// Domain separation prevents a plugin signature from authorizing a release.
import { createHash, createPublicKey, verify } from "node:crypto";

export const RELEASE_SIGNING_KEY_ID = "wepush-next-official-2026";
export const RELEASE_SIGNING_PUBLIC_KEY = "MCowBQYDK2VwAyEAhA5tGnKYYhv1THgZ5P7MnFXbr3z0B1Q0dpwtTPOCyhA=";
export const RELEASE_METADATA_FILE = "release-metadata.json";
export const RELEASE_SIGNATURE_FILE = "release-metadata.json.sig";
export const RELEASE_SIGNATURE_DOMAIN = "WePush Next release metadata v1\0";
export const RELEASE_SIGNATURE_REQUIRED_FROM = "1.6.0";
const repository = "rememberber/WePush";
const tagPattern = /^next-v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-[0-9A-Za-z.-]+)?$/;

export function metadataSignatureInput(metadata: Uint8Array): Buffer {
  return Buffer.concat([Buffer.from(RELEASE_SIGNATURE_DOMAIN), metadata]);
}

export function releaseMetadata(tag: string, commit: string, checksum: Uint8Array): Buffer {
  if (!tagPattern.test(tag) || !/^[a-f0-9]{40}$/.test(commit)) throw new Error("Invalid release tag or commit");
  return Buffer.from(JSON.stringify({ format: "wepush-next-release-v1", repository, tag, commit,
    keyId: RELEASE_SIGNING_KEY_ID, checksumSha256: createHash("sha256").update(checksum).digest("hex") }) + "\n");
}

export function verifyReleaseMetadata(metadata: Uint8Array, signature: Uint8Array, checksum: Uint8Array,
  expectedTag: string, trustedPublicKey = RELEASE_SIGNING_PUBLIC_KEY): void {
  if (metadata.length < 1 || metadata.length > 8192 || signature.length !== 64 || checksum.length < 1 || checksum.length > 256 * 1024)
    throw new Error("发行签名元数据大小无效");
  const key = createPublicKey({ key: Buffer.from(trustedPublicKey, "base64"), format: "der", type: "spki" });
  if (key.asymmetricKeyType !== "ed25519" || !verify(null, metadataSignatureInput(metadata), key, signature))
    throw new Error("发行元数据签名校验失败");
  const parsed = JSON.parse(Buffer.from(metadata).toString("utf8"));
  // Exact canonical serialization rejects duplicate keys, unexpected fields and
  // mismatched release identifiers, with the checksum bound into the signature.
  if (parsed.tag !== expectedTag || !Buffer.from(metadata).equals(releaseMetadata(expectedTag, parsed.commit, checksum)))
    throw new Error("发行元数据版本或校验清单不匹配");
}
