import { createServer } from "node:http"
import { gate, inspect, loadBundle } from "./verify.mjs"
import { createHash } from "node:crypto"

const host = new URL(process.env.FUSION_HOST_ORIGIN)
const bundle = loadBundle()
if (host.origin !== process.env.FUSION_HOST_ORIGIN) {
  throw new Error("主站来源只能包含协议、域名和端口")
}
let check
if (process.argv[2] === "--local") {
  if (host.protocol !== "http:" || !["127.0.0.1", "localhost"].includes(host.hostname)) {
    throw new Error("本地调试仅允许回环地址")
  }
  inspect(bundle)
} else {
  if (host.protocol !== "https:") {
    throw new Error("主站必须使用 HTTPS")
  }
  check = gate(bundle)
  check()
}
const views = [
  { name: "previs", code: bundle.code, css: `
  body { margin:0; color:#eef4fc; background:#171c25; font:14px system-ui }
  #stage { height:100dvh; touch-action:none }
  nav { display:flex; align-items:center; gap:8px; position:absolute; bottom:12px; left:12px }
  button { width:36px; height:36px; border-radius:12px; background:#343f50; color:inherit; border:0; font-size:24px }
` },
  { name: "art", code: bundle.art, css: "body{margin:0}#root{height:100dvh;touch-action:none;user-select:none}svg{display:block}" },
].map(view => {
  const sha = createHash("sha256").update(view.code).digest()
  const styleHash = createHash("sha256").update(view.css).digest("base64")
  return { ...view, path: "/" + sha.toString("hex"), styleHash, sha }
})

createServer((req, res) => {
  res.setHeader("Cache-Control", "no-store")
  if (check) {
    try {
      check()
    } catch (error) {
      console.error("独立编辑器已停用", error.message)
      res.writeHead(503)
      res.end()
      return
    }
  }
  res.setHeader("Referrer-Policy", "no-referrer")
  res.setHeader("X-Content-Type-Options", "nosniff")
  const view = views.find(item => req.url.startsWith(item.path + "/"))
  if (!view) {
    res.writeHead(404)
    res.end()
    return
  }
  const { name, path, sha, styleHash, css, code } = view
  if (req.url === path + "/notices.txt") {
    res.writeHead(200, { "Content-Type": "text/plain;charset=utf-8" })
    res.end(bundle.notices)
    return
  }
  if (req.url === path + "/" + name + ".js") {
    res.writeHead(200, { "Content-Type": "application/javascript" })
    res.end(code)
    return
  }
  if (req.url !== path + "/") {
    res.writeHead(404)
    res.end()
    return
  }
  res.writeHead(200, {
    "Content-Type": "text/html;charset=utf-8",
    "Content-Security-Policy": `default-src 'none'; img-src blob:; connect-src blob:; script-src 'self'; style-src 'sha256-${styleHash}'; frame-ancestors ${host.origin}; base-uri 'none'; form-action 'none'`,
  })
  res.end(`<!doctype html><html lang="zh"><meta name="host" content="${host.origin}"><style>${css}</style>
    <div id="root"></div><script src="${name}.js" integrity="sha256-${sha.toString("base64")}"></script></html>`)
}).listen(Number(process.env.PORT ?? "34971"), "127.0.0.1")
