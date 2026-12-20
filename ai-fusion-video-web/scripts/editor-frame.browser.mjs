import assert from "node:assert/strict"
import { createHash } from "node:crypto"
import { readFile } from "node:fs/promises"
import test from "node:test"
import { chromium } from "playwright-core"
import ts from "typescript"

// 只替换子窗口的渲染器。主站使用实际桥接代码，窗口来源、导航、端口转交和消息队列由 Chrome 执行。
const host = "https://studio.invalid"
const stage = "https://previs.invalid"

function peer() {
  window.connections = 0
  window.addEventListener("message", ({ data, ports, origin, source }) => {
    if (source !== parent || origin !== "https://studio.invalid") {
      return
    }
    if (data.type === "challenge") {
      window.ready = {
        ...data, type: "ready", editor: "previs", bundle: location.pathname.slice(1, -1),
        actions: ["move", "capture", "frame", "captureFailed"],
      }
    } else if (data.type === "connect") {
      window.connections++
      const { instanceId, protocol, shotId, point } = data
      const port = ports[0]
      window.move = (seq, x, instance = instanceId) => port.postMessage({
        type: "move", protocol, instanceId: instance, seq, value: { shotId, point: { ...point, x } },
      })
      port.onmessage = event => {
        window.request = event.data
      }
      port.postMessage({ instanceId, protocol, type: "mounted", seq: 1, value: data.actions })
    } else if (data.type === "checkpoint") {
      window.checked = true
    }
  })
}

async function launch(t, world) {
  const browser = await chromium.launch({ channel: "chrome", args: world ? ["--enable-unsafe-swiftshader"] : [] })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const errors = []
  page.on("pageerror", error => errors.push(error.message))
  t.after(() => assert.deepEqual(errors, []))
  const lib = new URL("../lib/editor/", import.meta.url)
  const catalog = await readFile(new URL("catalog.json", lib), "utf8")
  const modules = new Map([["/catalog.json", "export default " + catalog]])
  for (const name of ["frame", "terrain-protocol", "registry", "dialogue", "channel", "local-recovery", "art-layers"]) {
    const text = await readFile(new URL(name + ".ts", lib), "utf8")
    modules.set("/" + name, ts.transpileModule(text, {
      compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext },
    }).outputText)
  }
  await page.route("**/*", route => {
    const url = new URL(route.request().url())
    if (url.origin === stage && world && url.pathname === "/" + world.digest + "/") {
      return route.fulfill({ contentType: "text/html", body:
        '<!doctype html><meta name="host" content="' + host + '"><div id="root"></div><script src="/previs.js"></script>' })
    }
    if (url.origin === stage && world && url.pathname === "/previs.js") {
      return route.fulfill({ contentType: "text/javascript", body: world.code })
    }
    if (url.origin === stage) {
      return route.fulfill({ contentType: "text/html", body: "<script>(" + peer.toString() + ")()</script>" })
    }
    if (url.origin === host && url.pathname === "/") {
      return route.fulfill({ contentType: "text/html", body: "<!doctype html><body></body>" })
    }
    if (url.origin === host && modules.has(url.pathname)) {
      return route.fulfill({ contentType: "text/javascript", body: modules.get(url.pathname) })
    }
    return route.abort()
  })
  await page.goto(host)
  await page.evaluate(async origin => {
    window.process = { env: { NEXT_PUBLIC_PREVIS_ORIGIN: origin } }
    const { attachFrame } = await import("/frame")
    window.addEventListener("message", event => {
      if (event.data?.type === "checkpoint") {
        event.source.postMessage(event.data, event.origin)
      }
    })
    window.edits = []
    window.failures = []
    window.views = {}
    window.mount = (id, editable) => {
      window.views[id] = attachFrame(document.body, id, id, { x: 0, z: 0, yaw: 0 }, editable,
        point => window.edits.push([id, point.x]), () => window.failures.push(id))
    }
  }, stage)
  return page
}

async function open(page, id, editable = true) {
  const url = stage + "/" + id + "/"
  const navigation = page.waitForEvent("framenavigated", frame => frame.url() === url)
  await page.evaluate(args => window.mount(...args), [id, editable])
  const frame = await navigation
  await frame.waitForFunction(() => window.ready)
  return frame
}

async function assertDisconnected(frame) {
  await frame.waitForFunction(() => window.checked)
  assert.equal(await frame.evaluate(() => {
    window.checked = false
    return window.connections
  }), 0)
}

async function connect(frame) {
  await frame.evaluate(origin => {
    parent.postMessage(window.ready, origin)
    parent.postMessage(window.ready, origin)
    // 与握手同一消息队列，等重放被处理后再断言，不依赖固定延时。
    parent.postMessage({ type: "checkpoint" }, origin)
  }, host)
  await frame.waitForFunction(() => window.checked)
  assert.equal(await frame.evaluate(() => window.connections), 1)
}

test("跨窗口及旧握手不能接管视图，重载期间拒绝旧导出，另一实例仍可编辑", async t => {
  const page = await launch(t)
  const a = await open(page, "11")
  const b = await open(page, "12")
  const old = await a.evaluate(() => window.ready)
  // 同一挑战分别错来源、错窗口、错协议和错挑战。合法握手之前不能转交端口。
  await page.evaluate(({ ready, origin }) => {
    const first = window.frames[0]
    const second = window.frames[1]
    function deliver(source, from, data) {
      window.dispatchEvent(new MessageEvent("message", { source, origin: from, data }))
    }
    deliver(first, location.origin, ready)
    deliver(second, origin, ready)
    deliver(first, origin, { ...ready, protocol: 2 })
    deliver(first, origin, { ...ready, instanceId: crypto.randomUUID() })
    deliver(first, origin, { ...ready, challenge: crypto.randomUUID() })
    first.postMessage({ type: "checkpoint" }, origin)
  }, { ready: old, origin: stage })
  await assertDisconnected(a)
  await connect(a)
  await connect(b)
  await a.evaluate(() => window.move(2, 3))
  await page.waitForFunction(() => window.edits.length === 1)
  await page.evaluate(() => {
    window.capture = window.views[11].capture("KEYFRAME", { x: 3, z: 0, yaw: 0 }, 1000, "")
      .then(() => "完成", error => error.message)
  })
  await a.waitForFunction(() => window.request?.type === "capture")
  await a.evaluate(() => location.reload())
  await page.waitForFunction(() => window.failures.length === 1)
  assert.match(await page.evaluate(() => window.capture), /视图已关闭/)
  const reopened = await open(page, "11")
  await reopened.evaluate(({ old, host }) => {
    parent.postMessage(old, host)
    parent.postMessage({ type: "checkpoint" }, host)
  }, { old, host })
  await assertDisconnected(reopened)
  await connect(reopened)
  await reopened.evaluate(id => window.move(2, 5, id), old.instanceId)
  await page.waitForFunction(() => window.failures.length === 2)
  await b.evaluate(() => window.move(2, -1))
  await page.waitForFunction(() => window.edits.length === 2)
  assert.deepEqual(await page.evaluate(() => [window.edits, window.failures]), [
    [["11", 3], ["12", -1]], ["11", "11"],
  ])
})

// 历史版与可编辑版可以同页打开，误发的落点、跳号或重放绝不能修改历史或覆盖最新站位。
test("只读、跳号和重放的移动不落入草稿，关闭后旧端口失效", async t => {
  const page = await launch(t)
  const history = await open(page, "21", false)
  await connect(history)
  await history.evaluate(() => window.move(2, 2))
  await page.waitForFunction(() => window.failures.length === 1)
  const skipped = await open(page, "22")
  await connect(skipped)
  await skipped.evaluate(() => window.move(3, 4))
  await page.waitForFunction(() => window.failures.length === 2)
  const replay = await open(page, "23")
  await connect(replay)
  await replay.evaluate(() => {
    window.move(2, -3)
    window.move(2, 5)
    window.move(3, 7)
  })
  await page.waitForFunction(() => window.failures.length === 3)
  assert.equal(await page.locator("iframe").count(), 0)
  assert.deepEqual(await page.evaluate(() => [window.edits, window.failures]), [
    [["23", -3]], ["21", "22", "23"],
  ])
})

test("来源与挑战相同也不能让缺少必需动作的渲染器接收工程", async t => {
  const page = await launch(t)
  const frame = await open(page, "15")
  await page.evaluate(() => {
    window.addEventListener("fusion:editor-error", event => {
      window.failureReason = event.detail.reason
    })
  })
  await frame.evaluate(origin => parent.postMessage({ ...window.ready, actions: ["capture"] }, origin), host)
  await page.waitForFunction(() => window.failures.length === 1)
  assert.equal(await page.evaluate(() => window.failureReason), "capability")
  assert.equal(await page.locator("iframe").count(), 0)
})

test("本地草稿跨刷新恢复，保留选中镜和播放时间，密钥不可导出，换身份或篡改元数据失败，过时的删除不能清除新副本", async t => {
  const page = await launch(t)
  const grant = await page.evaluate(async () => {
    const store = await import("/local-recovery")
    const grant = { enabled: true, bucket: crypto.randomUUID(),
      key: btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))) }
    const access = await store.accessKey(grant)
    const draft = { value: { schema: 1, description: "场景", lines: ["别走"], reason: "调词" },
      digest: "d", shot: "432", timeMs: 6083.4, operation: "request" }
    const row = await store.seal(access, crypto.randomUUID(), { revision: 3 }, draft)
    await store.persist(row)
    return grant
  })
  await page.reload()
  const result = await page.evaluate(async grant => {
    const store = await import("/local-recovery")
    const access = await store.accessKey(grant)
    const [copy] = await store.listCopies(grant.bucket, "")
    const row = await store.loadCopy(copy)
    const base = { schema: 1, lines: ["走吧"] }
    const snapshot = { revision: 3, contentDigest: "d" }
    const read = (actor, record) => store.unseal(actor, record, snapshot, base)
    const saved = await read(access, row)
    const other = await store.accessKey({ ...grant, key: btoa(String.fromCharCode(...new Uint8Array(32))) })
    const attempts = await Promise.allSettled([
      read(access, { ...row, modified: row.modified + 1 }), read(other, row),
      read(access, { ...row, modified: Date.now() - 86400000 }),
    ])
    await store.persist(await store.seal(access, row.slot, snapshot, saved))
    await store.discard(copy.slot, copy.token)
    const [current] = await store.listCopies(grant.bucket, "")
    await store.discard(current.slot, current.token)
    return [access.key.extractable, saved.value.lines, saved.shot, saved.timeMs, attempts.map(result => result.status),
      current.token !== copy.token, await store.listCopies(grant.bucket, "")]
  }, grant)
  assert.deepEqual(result, [false, ["别走"], "432", 6083.4, ["rejected", "rejected", "rejected"], true, []])
})

// 使用实际构建的三维视图。首帧诊断不能抢在挂载确认之前，后续道具诊断须通过同一个实例返回。
test("真实三维视图完成挂载后才报告道具异常，回拖后恢复", async t => {
  const code = await readFile(new URL("../../editor-packages/previs/dist/previs.js", import.meta.url))
  const digest = createHash("sha256").update(code).digest("hex")
  const page = await launch(t, { code, digest })
  await page.evaluate(async bundle => {
    const { attachFrame } = await import("/frame")
    const point = { x: 0, y: 0, z: 0 }
    const plan = {
      object: 0, members: [], start: 0,
      clips: [{ kind: "effect", effect: "explosion", start: 0, end: 1, rate: 1, sourceIn: 0, parts: ["node/99"] }],
    }
    const direction = { plans: [plan], cameras: [] }
    const controls = {
      direction, edits: [], camera: -1, shot: -1, playback: { time: 0.5, running: false, blackout: false },
    }
    window.reports = []
    const controller = attachFrame(document.body, bundle, "scene", { x: 0, z: 0, yaw: 0 }, false,
      () => window.failures.push("move"), () => window.failures.push("unmounted"), {
        controls,
        missed: (contacts, parts) => window.reports.push({ contacts, parts }),
        view: {
          ...direction, files: [], format: "16:9", grid: false,
          view: { position: { x: 1, y: 2, z: 4 }, target: point },
          objects: [{ visible: true, shape: "box", color: "#aabbcc", model: -1, rotation: point,
            scale: { x: 1, y: 1, z: 1 }, position: point }],
          climate: { wind: 0, rain: 0, snow: 0, mist: 0, angle: 0, hail: 0, sand: 0, cover: 0, aurora: 1,
            rainbow: 0, thunder: 0, meteors: 0 },
        },
      })
    window.stopPlayback = () => controller.updateScene({ ...controls, playback: undefined })
  }, digest)
  await page.waitForFunction(() => window.reports.length || window.failures.length)
  assert.deepEqual(await page.evaluate(() => [window.reports, window.failures]), [[{ contacts: [], parts: [0] }], []])
  await page.evaluate(() => window.stopPlayback())
  await page.waitForFunction(() => window.reports.length === 2)
  assert.deepEqual(await page.evaluate(() => window.reports[1]), { contacts: [], parts: [] })
})

// 故障实例必须退出，另一实例和再打开的实例都要能实际出图。
test("反复开关白模后，WebGL 上下文丢失和脚本异常只关闭出错的视图", async t => {
  const code = await readFile(new URL("../../editor-packages/previs/dist/previs.js", import.meta.url))
  const digest = createHash("sha256").update(code).digest("hex")
  const page = await launch(t, { code, digest })
  await page.evaluate(async bundle => {
    const { attachFrame } = await import("/frame")
    const point = { x: 0, z: 0, yaw: 0, staging: { view: 4, extras: 1 } }
    window.openStage = id => {
      window.views[id] = attachFrame(document.body, bundle, id, point, true,
        () => window.edits.push(id), () => window.failures.push(id))
    }
    window.renderStage = async id => {
      const blob = await window.views[id].capture("KEYFRAME", point, 0, "")
      const bitmap = await createImageBitmap(blob)
      const valid = bitmap.width > 0 && bitmap.height > 0
      bitmap.close()
      return valid
    }
    window.openStage("stable")
  }, digest)
  await page.frameLocator("iframe").locator("canvas").first().waitFor()
  page.setDefaultTimeout(15000)
  const mount = async () => {
    const [child] = await Promise.all([
      page.waitForEvent("frameattached"),
      page.evaluate(() => window.openStage("second")),
    ])
    await child.locator("canvas").first().waitFor()
    await page.waitForFunction(() => window.renderStage("second").catch(error => {
      if (error.message === "请等待预演视图就绪") {
        return false
      }
      throw error
    }))
    return child
  }
  for (let i = 0; i < 8; i++) {
    const child = await mount()
    await Promise.all([
      page.waitForEvent("framedetached", frame => frame === child),
      page.evaluate(() => window.views.second.dispose()),
    ])
  }
  const lost = await mount()
  await lost.evaluate(() => document.querySelector("canvas").getContext("webgl2").getExtension("WEBGL_lose_context").loseContext())
  await page.waitForFunction(() => window.failures.length === 1)
  assert.equal(await page.evaluate(() => window.renderStage("stable")), true)
  const broken = await mount()
  await broken.evaluate(() => window.dispatchEvent(new ErrorEvent("error")))
  await page.waitForFunction(() => window.failures.length === 2)
  await mount()
  assert.equal(await page.evaluate(() => window.renderStage("stable")), true)
  assert.deepEqual(await page.evaluate(() => [window.failures, window.edits]), [["second", "second"], []])
  await page.evaluate(() => {
    window.views.stable.dispose()
    window.views.second.dispose()
  })
  assert.equal(await page.locator("iframe").count(), 0)
})
