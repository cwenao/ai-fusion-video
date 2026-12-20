import { linkSync, mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from "node:fs"
import { isAbsolute, join } from "node:path"
import { sha256 } from "./verify.mjs"

// 对相同编辑器版本保留唯一的制品摘要。并发归档时只允许另一个归档绑定相同字节。
function reserve(folder, staging, item) {
  const name = sha256(JSON.stringify([item.editorId, item.editorVersion]))
  const path = join(folder, name)
  const temp = join(staging, name)
  const body = JSON.stringify({
    editorId: item.editorId, editorVersion: item.editorVersion, bundleSha256: item.bundleSha256,
  })
  writeFileSync(temp, body, { flag: "wx", mode: 0o444 })
  try {
    linkSync(temp, path)
  } catch (error) {
    if (error.code !== "EEXIST") {
      throw error
    }
    if (readFileSync(path, "utf8") !== body) {
      throw new Error("同版本已有不同制品，请升级 " + item.editorId)
    }
  }
}

export function archive(bundle, { release, signer, signature }, root) {
  if (!root || !isAbsolute(root)) {
    throw new Error("请指定独立归档目录的绝对路径")
  }
  const versions = join(root, "versions")
  mkdirSync(versions, { recursive: true })
  const staging = mkdtempSync(join(root, ".pending-"))
  const output = join(staging, "package")
  try {
    mkdirSync(join(output, "dist"), { recursive: true })
    const files = {
      "dist/release.json": bundle.manifest, "dist/release.sig": signature,
      "dist/art.js": bundle.art, "dist/previs.js": bundle.code, "dist/catalog.json": bundle.catalog,
      "dist/notices.txt": bundle.notices, "verify.mjs": bundle.verifier, "serve.mjs": bundle.host,
      "signer.sha256": signer,
    }
    for (const [name, bytes] of Object.entries(files)) {
      writeFileSync(join(output, name), bytes, { flag: "wx", mode: 0o444 })
    }
    const sources = join(output, "sources")
    mkdirSync(sources)
    const seen = new Set()
    for (const source of [...release.sources, { path: "package-lock.json", sha256: release.packageLockSha256 }]) {
      if (seen.has(source.sha256)) {
        continue
      }
      const data = readFileSync(source.path)
      if (sha256(data) !== source.sha256) {
        throw new Error("归档期间构建输入发生变化")
      }
      writeFileSync(join(sources, source.sha256), data, { flag: "wx", mode: 0o444 })
      seen.add(source.sha256)
    }
    for (const item of JSON.parse(bundle.catalog)) {
      reserve(versions, staging, item)
    }
    renameSync(output, join(root, sha256(bundle.manifest)))
  } finally {
    rmSync(staging, { force: true, recursive: true })
  }
}
