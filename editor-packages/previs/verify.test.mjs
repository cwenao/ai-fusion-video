import assert from "node:assert/strict"
import { generateKeyPairSync, sign } from "node:crypto"
import { mkdtempSync, readFileSync, rmSync, unlinkSync, writeFileSync } from "node:fs"
import { tmpdir } from "node:os"
import { join } from "node:path"
import { archive } from "./archive.mjs"
import { restore } from "./restore-archive.mjs"
import { test } from "node:test"
import { authenticate, authorize, fingerprint, sha256 } from "./verify.mjs"

const { privateKey, publicKey } = generateKeyPairSync("ed25519")

function issue(protocol = 1, code = Buffer.from("void 0"), extra = []) {
  const capabilities = ["document.read", "object.read", "draft.save", "artifact.stage"]
  const art = Buffer.from("void 2")
  const catalog = Buffer.from(JSON.stringify([{
    editorVersion: "0.9.0", bundleKey: "fusion.previs.0.9.0", readOnlyVersions: [],
    editorId: "fusion.previs", protocol, runtime: "isolated", schema: { read: [1], write: 1 },
    bundleSha256: sha256(code), capabilities: [...capabilities, ...extra],
  }, {
    editorVersion: "0.5.0", bundleKey: "fusion.art.0.5.0", readOnlyVersions: [],
    editorId: "fusion.art", protocol: 1, runtime: "isolated", schema: { read: [1], write: 1 },
    bundleSha256: sha256(art), capabilities,
  }]))
  const notices = Buffer.from("test license")
  const host = Buffer.from("host")
  const verifier = Buffer.from("verifier")
  const manifest = Buffer.from(JSON.stringify({
    format: 2, sources: [], packageLockSha256: sha256(readFileSync(new URL("./package-lock.json", import.meta.url))),
    catalogSha256: sha256(catalog),
    noticesSha256: sha256(notices),
    hostSha256: sha256(host),
    verifierSha256: sha256(verifier),
  }))
  const signature = sign(null, manifest, privateKey)
  return { bundle: { manifest, code, art, catalog, notices, host, verifier }, signature, digest: sha256(manifest) }
}

test("只接受指定签署人和当前核准的版本，旧版即使签名有效也不能替换", () => {
  const { bundle, signature, digest } = issue()
  const previous = issue(1, Buffer.from("void 1"))
  const other = generateKeyPairSync("ed25519")
  assert.doesNotThrow(() => authenticate(bundle, publicKey, digest, signature))
  assert.throws(() => authenticate(bundle, other.publicKey, digest, signature), /签名无效/)
  assert.throws(() => authenticate(previous.bundle, publicKey, digest, previous.signature), /核准版本/)
  assert.throws(() => authenticate(previous.bundle, publicKey, previous.digest, signature), /签名无效/)
})

test("有效签名不能让被替换的脚本、目录、宿主或依赖声明通过核验", () => {
  const { bundle, signature, digest } = issue()
  for (const file of ["code", "art", "catalog", "host", "verifier", "notices"]) {
    const changed = { ...bundle, [file]: Buffer.from("changed") }
    assert.throws(() => authenticate(changed, publicKey, digest, signature), /摘要不符/, file)
  }
})

test("签发了超出读写能力的协议时，启动前拒绝执行", () => {
  const { bundle, signature, digest } = issue(2)
  assert.throws(() => authenticate(bundle, publicKey, digest, signature), /不兼容/)
})

test("每份制品只允许一把指定公钥，轮换重叠期、到期及紧急撤销均按核准记录执行", () => {
  const { bundle, signature, digest } = issue()
  const other = generateKeyPairSync("ed25519")
  const current = {
    digest, publicKeyPem: publicKey.export({ type: "spki", format: "pem" }),
    validFrom: "2026-12-18T00:00:00.000Z", validUntil: "2026-12-22T00:00:00.000Z",
  }
  const rotated = {
    ...current, digest: sha256("new-release"), publicKeyPem: other.publicKey.export({ type: "spki", format: "pem" }),
  }
  const approved = (releases, revoked = []) =>
    authorize(bundle, signature, digest, { version: 1, releases, revoked })
  const reader = approved([rotated, current])
  const begin = Date.parse(current.validFrom)
  assert.throws(() => reader.check(begin - 1), /期限/)
  assert.equal(reader.check(begin).signer, fingerprint(publicKey))
  assert.throws(() => reader.check(Date.parse(current.validUntil)), /期限/)
  assert.throws(() => approved([{ ...rotated, digest }]), /签名无效/)
  assert.throws(() => approved([current, current]), /唯一/)
  for (const revoked of [digest, fingerprint(publicKey), sha256(bundle.code), sha256(bundle.art)]) {
    assert.throws(() => approved([current, rotated], [revoked]), /撤销/)
  }
})

test("拒绝签名目录内重复或越界的扩展能力", () => {
  for (const action of ["draft.save", "billing.submit"]) {
    const { bundle, signature, digest } = issue(1, undefined, [action])
    assert.throws(() => authenticate(bundle, publicKey, digest, signature), /不兼容/)
  }
})

test("归档以外部核准为准，隔离还原拒绝撤销记录和调包后的构建输入", () => {
  const root = mkdtempSync(join(tmpdir(), "fusion-archive-"))
  try {
    const { bundle, signature, digest } = issue()
    const release = JSON.parse(bundle.manifest)
    archive(bundle, { release, signer: fingerprint(publicKey), signature }, root)
    const trust = { version: 1, revoked: [], releases: [{
      publicKeyPem: publicKey.export({ type: "spki", format: "pem" }), digest,
      validFrom: new Date(Date.now() - 60000).toISOString(), validUntil: new Date(Date.now() + 60000).toISOString(),
    }] }
    const { dir } = restore(root, digest, trust, root)
    assert.deepEqual(readFileSync(join(dir, "dist/previs.js")), bundle.code)
    assert.throws(() => restore(root, digest, { ...trust, revoked: [digest] }, root), /撤销/)
    const file = join(root, digest, "sources", release.packageLockSha256)
    unlinkSync(file)
    writeFileSync(file, "changed")
    assert.throws(() => restore(root, digest, trust, root), /构建输入/)
  } finally {
    rmSync(root, { recursive: true, force: true })
  }
})
