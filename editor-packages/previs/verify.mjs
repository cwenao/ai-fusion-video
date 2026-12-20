import { createHash, createPublicKey, verify } from "node:crypto"
import { readFileSync } from "node:fs"

export const sha256 = value => createHash("sha256").update(value).digest("hex")

export function loadBundle() {
  const read = path => readFileSync(new URL(path, import.meta.url))
  return {
    manifest: read("dist/release.json"),
    catalog: read("dist/catalog.json"),
    code: read("dist/previs.js"),
    art: read("dist/art.js"),
    notices: read("dist/notices.txt"),
    host: read("serve.mjs"),
    verifier: read("verify.mjs"),
  }
}

const grants = new Set(["document.read", "object.read", "media.preview", "artifact.stage",
  "draft.save", "analysis.request", "proposal.create", "ai.suggest", "scene.source"])

export function inspect(bundle) {
  const release = JSON.parse(bundle.manifest)
  if (release.format !== 2 || sha256(bundle.catalog) !== release.catalogSha256 ||
      sha256(bundle.notices) !== release.noticesSha256 || sha256(bundle.host) !== release.hostSha256 ||
      sha256(bundle.verifier) !== release.verifierSha256) {
    throw new Error("编辑器清单、启动文件或许可摘要不符")
  }
  const editors = JSON.parse(bundle.catalog)
  const views = editors.filter(item => item.runtime === "isolated")
  const previs = views.find(item => item.editorId === "fusion.previs")
  const art = views.find(item => item.editorId === "fusion.art")
  if (views.length !== 2 || !previs || !art || previs.bundleSha256 === art.bundleSha256 ||
      new Set(editors.map(item => item.editorId)).size !== editors.length ||
      editors.some(item => item.protocol !== 1 || item.schema.write !== 1 || !item.schema.read.includes(1) ||
        !/^[0-9]+[.][0-9]+[.][0-9]+$/.test(item.editorVersion) ||
        item.bundleKey !== item.editorId + "." + item.editorVersion ||
        !Array.isArray(item.capabilities) || new Set(item.capabilities).size !== item.capabilities.length ||
        item.capabilities.some(name => !grants.has(name)) ||
        !(["fusion.sequence", "fusion.sound"].includes(item.editorId) ?
          ["document.read", "draft.save", "proposal.create", "media.preview"] :
          ["document.read", "object.read", "draft.save", "artifact.stage"]).every(name => item.capabilities.includes(name)) ||
        (item.capabilities.includes("scene.source") && item.editorId !== "fusion.previs") ||
        !Array.isArray(item.readOnlyVersions) || item.readOnlyVersions.includes(item.editorVersion))) {
    throw new Error("编辑器协议或工程版本不兼容")
  }
  if (sha256(bundle.art) !== art.bundleSha256) {
    throw new Error("美术脚本摘要不符")
  }
  if (sha256(bundle.code) !== previs.bundleSha256) {
    throw new Error("预演脚本摘要不符")
  }
  return release
}

// 信任的公钥和本次核准的摘要分别来自部署环境，不能随制品自行替换。
export function authenticate(bundle, publicKey, digest, signature) {
  if (publicKey.asymmetricKeyType !== "ed25519" || publicKey.type !== "public" ||
      !verify(null, bundle.manifest, publicKey, signature)) {
    throw new Error("编辑器制品签名无效")
  }
  if (sha256(bundle.manifest) !== digest) {
    throw new Error("编辑器制品与核准版本不匹配")
  }
  return inspect(bundle)
}

export function fingerprint(publicKey) {
  return sha256(publicKey.export({ type: "spki", format: "der" }))
}

// 清单摘要由外部部署配置固定。轮换时逐版指定唯一签名者，撤销项优先于有效期和批准。
export function authorize(bundle, signature, digest, policy) {
  const hash = /^[0-9a-f]{64}$/
  if (policy.version !== 1 || !hash.test(digest) || !Array.isArray(policy.releases) ||
      !Array.isArray(policy.revoked) || policy.revoked.some(value => typeof value !== "string" || !hash.test(value))) {
    throw new Error("请核对编辑器信任策略")
  }
  const matching = policy.releases.filter(item => item.digest === digest)
  if (matching.length !== 1) {
    throw new Error("制品须有唯一的核准记录")
  }
  const { publicKeyPem, validFrom, validUntil } = matching[0]
  const start = Date.parse(validFrom)
  const end = Date.parse(validUntil)
  if (!(start < end) || new Date(start).toISOString() !== validFrom || new Date(end).toISOString() !== validUntil ||
      typeof publicKeyPem !== "string" || !publicKeyPem.startsWith("-----BEGIN PUBLIC KEY-----")) {
    throw new Error("请核对签名公钥与核准期限")
  }
  const key = createPublicKey(publicKeyPem)
  const release = authenticate(bundle, key, digest, signature)
  const signer = fingerprint(key)
  const blocked = new Set(policy.revoked)
  if ([digest, signer, ...JSON.parse(bundle.catalog).map(item => item.bundleSha256)].some(value => blocked.has(value))) {
    throw new Error("制品或签名公钥已撤销")
  }
  return {
    check(now) {
      if (now < start || now >= end) {
        throw new Error("制品不在核准期限内")
      }
      return { release, signer, signature }
    },
  }
}

export function gate(bundle) {
  const path = process.env.FUSION_EDITOR_TRUST_FILE
  const digest = process.env.FUSION_EDITOR_RELEASE_SHA256
  if (!path || !digest) {
    throw new Error("请配置编辑器信任策略和核准的制品摘要")
  }
  const signature = readFileSync(new URL("dist/release.sig", import.meta.url))
  let previous
  let authorized
  return () => {
    const policy = readFileSync(path, "utf8")
    if (previous !== policy) {
      authorized = authorize(bundle, signature, digest, JSON.parse(policy))
      previous = policy
    }
    return authorized.check(Date.now())
  }
}
