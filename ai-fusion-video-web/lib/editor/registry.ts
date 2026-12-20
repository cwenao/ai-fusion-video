import catalog from "./catalog.json"
import type { Descriptor } from "./types"

export function verify(descriptor: Descriptor) {
  const expected = catalog.find(row => row.editorId === descriptor.editorId)
  if (!expected || descriptor.protocol !== 1 || expected.bundleSha256 !== descriptor.bundleSha256 ||
      expected.editorVersion !== descriptor.editorVersion || expected.runtime !== descriptor.runtime ||
      expected.bundleKey !== descriptor.bundleKey || descriptor.schema.write !== 1 ||
      descriptor.schema.kind !== expected.schema.kind || !descriptor.schema.read.includes(1) ||
      descriptor.schema.read.length !== expected.schema.read.length ||
      !["readOnlyVersions", "capabilities", "effects", "subjects", "entries", "features"].every(field => {
        const name = field as "readOnlyVersions" | "capabilities" | "effects" | "subjects" | "entries" | "features"
        const values = descriptor[name]
        const installed = expected[name]
        return values.length === installed.length && installed.every(value => values.includes(value))
      })) {
    throw new Error("编辑器版本不匹配，请联系项目负责人")
  }
  return expected
}

export function frameOrigin() {
  const configured = process.env.NEXT_PUBLIC_PREVIS_ORIGIN
  if (!configured) {
    throw new Error("尚未配置独立编辑器服务")
  }
  const url = new URL(configured)
  const local = process.env.NODE_ENV === "development" && ["127.0.0.1", "localhost"].includes(url.hostname)
  if (url.origin === location.origin || url.origin !== configured || (url.protocol !== "https:" && !local)) {
    throw new Error("编辑器服务需要独立的安全来源")
  }
  return url.origin
}
