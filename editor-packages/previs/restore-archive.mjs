import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs"
import { isAbsolute, join } from "node:path"
import { authorize, sha256 } from "./verify.mjs"

// 在受信任的工具目录核验归档字节。目标只能是新建的隔离目录，不运行归档内的程序。
export function restore(root, digest, policy, destination) {
  const hash = /^[a-f0-9]{64}$/
  if (!root || !isAbsolute(root) || !destination || !isAbsolute(destination) || !hash.test(digest)) {
    throw new Error("请指定归档与隔离目录的绝对路径和核准的摘要")
  }
  const source = join(root, digest)
  const paths = {
    manifest: "dist/release.json", catalog: "dist/catalog.json", notices: "dist/notices.txt",
    art: "dist/art.js", code: "dist/previs.js", host: "serve.mjs", verifier: "verify.mjs",
  }
  const bundle = Object.fromEntries(Object.entries(paths).map(([name, path]) =>
    [name, readFileSync(join(source, path))]))
  const signature = readFileSync(join(source, "dist/release.sig"))
  const { release, signer } = authorize(bundle, signature, digest, policy).check(Date.now())
  if (readFileSync(join(source, "signer.sha256"), "utf8") !== signer) {
    throw new Error("归档签名者不符")
  }
  for (const item of JSON.parse(bundle.catalog)) {
    const key = sha256(JSON.stringify([item.editorId, item.editorVersion]))
    const record = JSON.parse(readFileSync(join(root, "versions", key)))
    if (record.editorId !== item.editorId || record.editorVersion !== item.editorVersion ||
        record.bundleSha256 !== item.bundleSha256) {
      throw new Error("归档版本与登记摘要不一致")
    }
  }
  const dir = mkdtempSync(join(destination, "editor-"))
  const save = (name, data) => writeFileSync(join(dir, name), data, { flag: "wx", mode: 0o444 })
  try {
    mkdirSync(join(dir, "dist"))
    mkdirSync(join(dir, "sources"))
    for (const [name, path] of Object.entries(paths)) {
      save(path, bundle[name])
    }
    save("dist/release.sig", signature)
    const sources = new Set([release.packageLockSha256, ...release.sources.map(item => item.sha256)])
    for (const sha of sources) {
      if (!hash.test(sha)) {
        throw new Error("归档输入摘要无效")
      }
      const data = readFileSync(join(source, "sources", sha))
      if (sha256(data) !== sha) {
        throw new Error("归档构建输入已变化")
      }
      save("sources/" + sha, data)
    }
    return { dir, digest, signer, sources: sources.size, catalogSha256: release.catalogSha256 }
  } catch (cause) {
    rmSync(dir, { recursive: true, force: true })
    throw cause
  }
}
