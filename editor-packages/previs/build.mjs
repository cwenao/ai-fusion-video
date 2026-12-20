import { build } from "esbuild"
import { readFileSync, writeFileSync } from "node:fs"
import { catalog, catalogPaths } from "./catalog.mjs"
import { sha256 } from "./verify.mjs"

const result = await build({
  entryPoints: { previs: "src/main.ts", art: "src/art/main.ts" },
  outdir: "dist",
  bundle: true,
  metafile: true,
  minify: true,
  define: {
    "process.env.NODE_ENV": '"production"',
    __VUE_OPTIONS_API__: "false",
    __VUE_PROD_DEVTOOLS__: "false",
    __VUE_PROD_HYDRATION_MISMATCH_DETAILS__: "false",
  },
})

// 从实际参与打包的模块提取依赖。新增非 MIT 依赖须先完成许可审核并更新发布规则。
const lock = readFileSync("package-lock.json")
const packages = JSON.parse(lock).packages
const modules = new Set()
for (const path of Object.keys(result.metafile.inputs)) {
  if (path.startsWith("node_modules/")) {
    const prefix = path.slice(0, path.lastIndexOf("node_modules/") + "node_modules/".length)
    const relative = path.slice(prefix.length)
    modules.add(prefix + relative.split("/").slice(0, relative.startsWith("@") ? 2 : 1).join("/"))
  }
}
const notices = ["Toonflow-app · 2112d7cd65374d11ce67f64790705618c261f597\n" + readFileSync("Toonflow.LICENSE", "utf8")]
const web = "../../ai-fusion-video-web/"
const archiveVersion = JSON.parse(readFileSync(web + "package.json")).dependencies.fflate
const archiveLock = readFileSync(web + "pnpm-lock.yaml", "utf8")
notices.push("demucs-web@1.0.2\n" + readFileSync(
  "../../ai-fusion-video/src/main/resources/editor/demucs-web.LICENSE", "utf8",
))
const archiveNotice = readFileSync("fflate.LICENSE", "utf8")
const archiveIntegrity = "sha512-cPJU47OaAoCbg0pBvzsgpTPhmhqI5eJjh/JIu8tPj5q+T7iLvW/JAYUqmE7KOB4R1ZyEhzBaIQpQpardBF5z8A=="
const archiveEntry = /^  fflate@0\.8\.2:\s+resolution: \{integrity: ([^}]+)\}/m.exec(archiveLock)
if (archiveVersion !== "0.8.2" || archiveEntry?.[1] !== archiveIntegrity) {
  throw new Error("请核对图片工程压缩组件的版本和许可")
}
notices.push("fflate@" + archiveVersion + "\n" + archiveNotice)
const dependencies = [...modules].sort().map(path => {
  const { name, version, license } = JSON.parse(readFileSync(path + "/package.json"))
  const pinned = packages[path]
  if (!pinned?.integrity || pinned.version !== version || license !== "MIT" || pinned.license !== license) {
    throw new Error("请核对依赖版本和许可 " + name)
  }
  const notice = readFileSync(path + "/LICENSE", "utf8")
  notices.push(name + "@" + version + "\n" + notice)
  return { name, version, license, integrity: pinned.integrity, noticeSha256: sha256(notice) }
})

const { manifest, sources } = catalog()
const licenses = notices.join("\n\n")
const release = {
  format: 2,
  catalogSha256: sha256(manifest),
  packageLockSha256: sha256(lock),
  archiveDependency: {
    name: "fflate", version: archiveVersion, license: "MIT", integrity: archiveIntegrity, noticeSha256: sha256(archiveNotice),
  },
  noticesSha256: sha256(licenses),
  hostSha256: sha256(readFileSync("serve.mjs")),
  verifierSha256: sha256(readFileSync("verify.mjs")),
  sources,
  dependencies,
}
writeFileSync("dist/notices.txt", licenses)
writeFileSync("dist/release.json", JSON.stringify(release, null, 2) + "\n")
writeFileSync("dist/catalog.json", manifest)
for (const path of catalogPaths) {
  writeFileSync(path, manifest)
}
