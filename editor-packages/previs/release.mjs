import { createPrivateKey, sign } from "node:crypto"
import { readFileSync, writeFileSync } from "node:fs"
import { isDeepStrictEqual } from "node:util"
import { catalog, catalogPaths } from "./catalog.mjs"
import { gate, inspect, loadBundle, sha256 } from "./verify.mjs"

import { archive } from "./archive.mjs"

const action = process.argv[2]
if (!["sign", "verify", "archive"].includes(action)) {
  throw new Error("请选择签署或核验")
}

const bundle = loadBundle()
const approval = action === "sign" ? undefined : gate(bundle)()
const release = approval ? approval.release : inspect(bundle)
const local = catalog()
if (!isDeepStrictEqual(local.sources, release.sources) || !bundle.catalog.equals(Buffer.from(local.manifest)) ||
    sha256(readFileSync("package-lock.json")) !== release.packageLockSha256 ||
    catalogPaths.some(path => !readFileSync(path).equals(bundle.catalog))) {
  throw new Error("主站、后端目录或构建输入与制品不匹配")
}

if (action === "sign") {
  const path = process.env.FUSION_EDITOR_SIGNING_KEY_FILE
  if (!path) {
    throw new Error("请配置离线签署私钥文件")
  }
  const privateKey = createPrivateKey(readFileSync(path))
  if (privateKey.asymmetricKeyType !== "ed25519") {
    throw new Error("请使用 Ed25519 签署密钥")
  }
  writeFileSync("dist/release.sig", sign(null, bundle.manifest, privateKey), { flag: "wx" })
}
if (action === "archive") {
  archive(bundle, approval, process.env.FUSION_EDITOR_ARCHIVE)
}
console.log(sha256(bundle.manifest))
