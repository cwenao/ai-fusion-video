// 用同一账号对冻结项目和还原副本分别执行。使用只读会话和临时下载凭证，不打印令牌、文件名或正文。
import assert from "node:assert/strict"
import { isDeepStrictEqual } from "node:util"
import { unzipSync } from "fflate"
import { createHash, randomUUID } from "node:crypto"

const { EDITOR_ORIGIN, EDITOR_PROJECT, EDITOR_TOKEN, EDITOR_EXPECTED_SHA256 } = process.env
const url = new URL(EDITOR_ORIGIN)
assert.equal(EDITOR_ORIGIN, url.origin, "请提供 API 来源，不含路径")
assert.ok(url.protocol === "https:" || url.protocol === "http:" && ["localhost", "127.0.0.1"].includes(url.hostname),
  "远端 API 须使用 HTTPS")
assert.match(EDITOR_PROJECT, /^[1-9]\d*$/)
assert.ok(EDITOR_TOKEN, "请设置验证账号的访问令牌")

const base = url.origin + "/api/production/v1/projects/" + EDITOR_PROJECT
const result = createHash("sha256")
const content = createHash("sha256")
const { EDITOR_EXPECTED_CONTENT_SHA256 } = process.env
const counts = { documents: 0, revisions: 0, frames: 0, sceneFiles: 0, artCandidates: 0, jobs: 0, proposals: 0 }
function record(kind, data) {
  const entry = JSON.stringify([kind, data], (_, v) => v && typeof v === "object" && !Array.isArray(v) ?
    Object.fromEntries(Object.entries(v).sort(([a], [b]) => a < b ? -1 : a > b ? 1 : 0)) : v) + "\n"
  result.update(entry)
  if (kind !== "project") {
    content.update(entry)
  }
}

async function request(path, { session, body, range } = {}) {
  const response = await fetch(base + path, {
    redirect: "error", method: body ? "POST" : "GET", signal: AbortSignal.timeout(30000),
    headers: {
      Authorization: "Bearer " + EDITOR_TOKEN,
      ...(body && { "Content-Type": "application/json", "Idempotency-Key": randomUUID() }),
      ...(session && { "X-Editor-Session": session.sessionId, "X-Editor-Epoch": String(session.epoch) }),
      ...(range && { Range: range }),
    },
    body: body && JSON.stringify(body),
  })
  assert.equal(response.status, range ? 206 : 200, "读取或关闭失败，请核对项目、授权及文件完整性 " + response.status)
  return response
}

async function read(path, session, body) {
  return (await request(path, { session, body })).json()
}

async function* pages(path) {
  let cursor
  while (true) {
    const page = await read(path + (cursor ? (path.includes("?") ? "&" : "?") + "after=" + cursor : ""))
    yield* page.items
    if (!page.hasMore) {
      return
    }
    assert.ok(page.cursor && page.cursor !== cursor && page.items.length > 0, "分页游标未前进")
    cursor = page.cursor
  }
}

// ZIP 包含时间信息，按展开后的内容核对。原件与修订中的每项调整必须可重建。
async function verifySceneExport(path, session, truman, expected) {
  const archive = await (await request(path + "/truman-export?original=false", { session })).arrayBuffer()
  const files = unzipSync(new Uint8Array(archive))
  assert.equal(Object.keys(files).length, truman.models.length + (truman.library ? 2 : 1), "场景导出文件数不符")
  if (truman.library) {
    assert.equal(createHash("sha256").update(files["characterAnimationData.json"]).digest("hex"),
      truman.library.sha256, "导出动作库摘要不符")
  }
  for (const model of truman.models) {
    assert.ok(files[model.path], "导出包缺少场景模型")
    assert.equal(createHash("sha256").update(files[model.path]).digest("hex"), model.sha256, "导出模型摘要不符")
  }
  for (const { index, axis, value } of truman.edits) {
    if (axis === "focalLength") {
      expected.cameras[index].frame.focalLength = value
    } else {
      assert.ok(["x", "y", "z"].includes(axis), "未知物体坐标")
      expected.objects[index].position[axis] = value
    }
  }
  for (const [field, value] of Object.entries(truman.motion ?? {})) {
    const keys = field.slice(1).split("/")
    const leaf = keys.pop()
    let parent = expected
    for (const key of keys) {
      assert.ok(Object.hasOwn(parent, key), "运动调整缺少来源")
      parent = parent[key]
    }
    assert.ok(/^[a-zA-Z0-9]+$/.test(leaf) && !(leaf in Object.prototype), "运动调整目标无效")
    parent[leaf] = value
  }
  const bytes = files["scene.json"]
  assert.ok(bytes && isDeepStrictEqual(JSON.parse(new TextDecoder().decode(bytes)), expected), "场景导出内容与保存的调整不一致")
  record("motionExport", createHash("sha256").update(bytes).digest("hex"))
  counts.motionExports = (counts.motionExports ?? 0) + 1
}

async function object(session, id, expected, parts) {
  const hash = createHash("sha256")
  let offset = 0
  let total
  do {
    const range = `bytes=${offset}-${offset + 4194303}`
    const res = await request("/editor-objects/" + id + "/content", { session, range })
    const header = /^bytes (\d+)-(\d+)\/(\d+)$/.exec(res.headers.get("content-range"))
    assert.ok(header && Number(header[1]) === offset, "分片起点不匹配")
    total ??= Number(header[3])
    assert.ok(total === Number(header[3]) && total <= 8388608)
    const data = Buffer.from(await res.arrayBuffer())
    offset += data.length
    assert.ok(data.length && Number(header[2]) + 1 === offset && offset <= total)
    hash.update(data)
    parts?.push(data)
  } while (offset < total)
  const sha = hash.digest("hex")
  if (expected) {
    assert.equal(sha, expected, "工程内容与修订摘要不匹配")
  }
  return sha
}

// 核对排镜能否落回该修订的分镜身份。自由候选不能冒用正式编号，锁时方案须保留原窗。
function verifyCoverage(draft, snapshot, timing) {
  const { coverage, shots, sourceWindows } = draft
  const refs = snapshot.baseRefs.slice(1)
  assert.deepEqual(shots.map(row => row.shot), refs, "排镜来源与修订引用不一致")
  assert.equal(sourceWindows.length, refs.length)
  assert.equal(coverage.windows.length, refs.length)
  assert.ok(coverage.names.length >= 2 && coverage.names.length <= 6)
  assert.equal(new Set(coverage.names).size, coverage.names.length)
  const locked = coverage.mode === "locked"
  if (locked) {
    assert.equal(coverage.cuts.length, refs.length)
  } else {
    assert.equal(coverage.mode, "free")
    assert.equal(timing, "free")
  }
  const ids = new Set()
  let end = 0
  for (const [i, cut] of coverage.cuts.entries()) {
    assert.ok(!ids.has(cut.id) && Number.isInteger(cut.camera) && cut.camera >= 0 &&
      cut.camera <= coverage.names.length, "镜头编号重复或机位缺失")
    assert.ok(cut.startMs === end && cut.endMs > end, "对白排镜时码中断")
    if (locked) {
      assert.equal(cut.id, refs[i].id)
      assert.equal(cut.endMs, sourceWindows[i].endMs)
      assert.equal(cut.endMs, shots[i].endMs)
    } else {
      assert.ok(!refs.some(ref => ref.id === cut.id), "候选误用正式镜头编号")
    }
    ids.add(cut.id)
    end = cut.endMs
  }
  assert.ok(end > 0)
  counts.dialoguePlans = (counts.dialoguePlans ?? 0) + 1
}

async function verifyDocument(doc) {
  const { documentId, editorId, subject, timing } = doc
  const descriptor = catalog.editors.find(item => item.editorId === editorId)
  assert.ok(descriptor, "缺少当前工程的读者")
  const entry = { assetItem: "asset", scriptScene: "script", shot: "shot", storyboardScene: "scene" }[subject.kind]
  const session = await read("/editor-sessions", undefined, {
    documentId, editorId, editorVersion: descriptor.editorVersion, subject, entry, timing, mode: "read",
  })
  try {
    assert.equal(session.mode, "read")
    assert.equal(session.snapshot.documentId, documentId)
    const root = "/documents/" + documentId
    const revisions = new Map()
    let next = 0
    for await (const rev of pages(root + "/revisions")) {
      assert.equal(rev.revision, next++, "修订链不连续")
      const snap = await read(root + "/revisions/" + rev.revision, session)
      assert.equal(snap.contentDigest, rev.contentDigest)
      assert.equal(snap.revision, rev.revision)
      assert.equal(snap.documentId, documentId)
      const parts = ["fusion.previs", "fusion.art"].includes(editorId) ? [] : undefined
      await object(session, snap.payloadId, snap.contentDigest, parts)
      if (editorId === "fusion.art") {
        const draft = JSON.parse(Buffer.concat(parts).toString("utf8"))
        const hashes = [...new Set(draft.layers.filter(layer => layer.sha256).map(layer => layer.sha256))]
        const files = snap.layerFiles ?? []
        assert.deepEqual(files.map(file => file.sha256), hashes, "美术图层原件与修订不一致")
        for (const [index, file] of files.entries()) {
          try {
            const pieces = []
            await object(session, file.objectId, file.sha256, pieces)
            const data = Buffer.concat(pieces)
            assert.equal(data.length, file.bytes)
            assert.equal(data.readUInt32BE(16), file.width)
            assert.equal(data.readUInt32BE(20), file.height)
          } catch (cause) {
            throw new Error(`美术工程 ${documentId} 第 ${rev.revision} 版的第 ${index + 1} 份图层原件核对失败`, { cause })
          }
          counts.layerFiles = (counts.layerFiles ?? 0) + 1
        }
        revisions.set(rev.revision, rev.contentDigest)
        const source = snap.media[0]
        if (!originals.has(source.mediaId)) {
          await verifyMedia(source.mediaId, source.sha256)
          originals.set(source.mediaId, source.sha256)
        }
        assert.equal(originals.get(source.mediaId), source.sha256, "同一美术原件存在不同的摘要")
      }
      counts.revisions++
      record("revision", [rev, snap])
      if (editorId === "fusion.previs") {
        const draft = JSON.parse(Buffer.concat(parts).toString("utf8"))
        const { truman } = draft
        if (draft.coverage) {
          verifyCoverage(draft, snap, timing)
        }
        if (truman) {
          let scene
          const files = new Map([truman.scene, ...truman.models].entries())
          if (truman.library) {
            files.set(17, truman.library)
          }
          for (const [slot, file] of files) {
            const path = root + "/revisions/" + rev.revision + "/truman/" + slot
            const bytes = await (await request(path, { session })).arrayBuffer()
            const digest = createHash("sha256").update(Buffer.from(bytes)).digest("hex")
            assert.equal(digest, file.sha256, "预演场景或模型原件摘要不符")
            record("sceneFile", [slot, file.objectId, digest])
            counts.sceneFiles++
            if (slot === 0) {
              scene = JSON.parse(new TextDecoder().decode(bytes))
            }
          }
          await verifySceneExport(root + "/revisions/" + rev.revision, session, truman, scene)
        }
        const frames = root + "/previs-frames"
        for (const ref of snap.baseRefs.filter(ref => ref.kind === "shot")) {
          const { items } = await read(frames + "?revision=" + rev.revision + "&shotId=" + ref.id, session)
          for (const item of items) {
            const bytes = await (await request(frames + "/" + item.id, { session })).arrayBuffer()
            assert.equal(createHash("sha256").update(Buffer.from(bytes)).digest("hex"), item.frame.sha256)
            counts.frames++
            record("frame", item)
          }
        }
      }
    }
    assert.equal(next - 1, doc.headRevision)
    assert.equal(session.snapshot.revision, doc.headRevision)
    if (editorId === "fusion.art") {
      let offset = 0
      while (true) {
        const page = await read(root + "/art?offset=" + offset, session)
        for (const item of page.items) {
          assert.equal(revisions.get(item.sourceRevision), item.sourceDigest, "美术导出未关联到原修订")
          if (item.texture) {
            counts.textures = (counts.textures ?? 0) + 1
          }
          if (item.nativeMask && item.candidateHash) {
            await verifyMedia(item.candidateMediaId, item.candidateHash)
            counts.artCandidates++
          } else if (item.candidateHash) {
            const data = await (await request("/art/" + item.id + "/candidate", { session })).arrayBuffer()
            const digest = createHash("sha256").update(Buffer.from(data)).digest("hex")
            assert.equal(digest, item.candidateHash, "局部重绘候选原件摘要不符")
            counts.artCandidates++
          }
          record("art", item)
        }
        if (!page.hasMore) {
          break
        }
        assert.ok(page.items.length > 0, "美术记录分页未前进")
        offset += page.items.length
      }
    }
    for await (const job of pages("/editor-jobs?documentId=" + documentId)) {
      const digest = job.resultObjectId && await object(session, job.resultObjectId)
      counts.jobs++
      record("job", [job, digest])
    }
  } finally {
    await read("/editor-sessions/" + session.sessionId + "/actions", session, { action: "CLOSE", epoch: session.epoch })
  }
}

// 使用受控原件入口，按流复算明文摘要。临时票据不写入日志、比对记录或重定向。
async function verifyMedia(id, expected) {
  assert.match(id, /^[a-f0-9-]{36}$/)
  const response = await fetch(url.origin + "/api/media-resources/" + id + "/access?download=true", {
    redirect: "error", method: "POST", signal: AbortSignal.timeout(30000),
    headers: { Authorization: "Bearer " + EDITOR_TOKEN },
  })
  assert.equal(response.status, 200, "无法核对制作媒体，请检查访问权限")
  const { code, data } = await response.json()
  assert.ok(code === 0 && data.resourceId === id && data.download, "制作媒体授权失败")
  const target = new URL(data.url, url)
  assert.ok(target.origin === url.origin && target.pathname === "/api/media-content/" + id, "制作媒体来源不符")
  const hash = createHash("sha256")
  try {
    const file = await fetch(target, { redirect: "error", signal: AbortSignal.timeout(300000) })
    if (file.status !== 200) {
      throw new Error("无法读取原件")
    }
    for await (const chunk of file.body) {
      hash.update(chunk)
    }
  } catch {
    throw new Error("制作媒体读取失败，请检查存储和访问权限。媒体编号 " + id)
  }
  assert.equal(hash.digest("hex"), expected, "制作媒体与清单不符。媒体编号 " + id)
}

// 冻结后在途任务可能继续结算。前后两轮必须一致，避免把不同时间点的记录合成一次成功的核对。
async function production(checkFiles) {
  const files = new Map()
  const hash = createHash("sha256")
  const stats = { productionEntries: 0, pins: 0, inFlight: 0, accepted: 0 }
  for await (const item of pages("/production/reconciliation")) {
    assert.match(item.sha256, /^[a-f0-9]{64}$/)
    hash.update(JSON.stringify([item.id, item.sha256]) + "\n")
    stats.productionEntries++
    stats.pins += item.media.length
    for (const source of item.media) {
      if (files.has(source.mediaId)) {
        assert.equal(files.get(source.mediaId), source.sha256, "同一制作媒体存在不同的摘要")
      }
      files.set(source.mediaId, source.sha256)
    }
    if (item.inFlight) {
      stats.inFlight++
    }
    if (item.kind === "EXPORT" && item.state === "ACCEPTED") {
      stats.accepted++
    }
  }
  if (checkFiles) {
    for (const [id, expected] of files) {
      await verifyMedia(id, expected)
    }
  }
  return { ...stats, mediaFiles: files.size, digest: hash.digest("hex") }
}

const originals = new Map()
const policy = await read("/editor-installation")
assert.equal(policy.mode, "FROZEN", "请在项目冻结后比对，避免扫描期间产生新修订")
if (process.env.EDITOR_OFFLINE === "1") {
  const tools = await read("/offline-tools")
  assert.equal(typeof tools.deflicker, "boolean")
  assert.ok(tools.models.length, "缺少离线权重清单")
  for (const entry of tools.models) {
    assert.match(entry.weight.sha256, /^[a-f0-9]{64}$/)
    assert.ok(!["UNREADABLE", "MISMATCH"].includes(entry.fileStatus), "离线权重损坏或不可读")
    assert.notEqual(entry.licenseStatus, "UNREADABLE", "许可文件不可读")
  }
  const enabled = []
  const known = new Map(tools.models.map(entry => [entry.weight.id, entry]))
  for (const item of tools.tools) {
    assert.ok(["DISABLED", "UNAPPROVED", "UNAVAILABLE", "READY"].includes(item.status), "未知的离线能力状态")
    if (item.status === "UNAVAILABLE") {
      throw new Error(item.tool + " 已核准，但运行环境探测失败")
    }
    if (item.status === "READY") {
      assert.match(item.digest, /^[a-f0-9]{64}$/)
      assert.ok(item.runtime && item.assets.length, "可执行工具缺少运行环境或模型")
      for (const asset of item.assets) {
        assert.deepEqual(asset, known.get(asset.weight.id), "运行模型与登记版本不一致")
        assert.equal(asset.fileStatus, "VERIFIED")
        assert.equal(asset.licenseStatus, "APPROVED")
        assert.match(asset.licenseSha256, /^[a-f0-9]{64}$/)
      }
      enabled.push(item.tool)
    }
  }
  counts.offlineEnabled = enabled
  counts.offlineWeights = tools.models.filter(row => row.fileStatus === "VERIFIED").length
  counts.deflicker = tools.deflicker
  record("offline", tools)
}
const before = process.env.EDITOR_PRODUCTION === "1" && await production(true)
const catalog = await read("/editors")
record("project", [EDITOR_PROJECT, policy.releases])
content.update(JSON.stringify([EDITOR_PROJECT, !!before, process.env.EDITOR_OFFLINE === "1"]) + "\n")
for await (const doc of pages("/documents")) {
  counts.documents++
  record("document", doc)
  await verifyDocument(doc)
}
assert.ok(counts.documents, "当前身份没有可核对的工程")
for await (const row of pages("/editor-proposals")) {
  counts.proposals++
  record("proposal", [row, await read("/editor-proposals/" + row.proposalId + "/diff")])
}
if (before) {
  const { digest, ...stats } = await production(false)
  assert.deepEqual({ ...stats, digest }, before, "制作记录在核对期间发生变化，请先核对在途任务")
  Object.assign(counts, stats)
  record("production", before)
}
assert.equal((await read("/editor-installation")).epoch, policy.epoch, "检查期间项目模式有变化")
const sha256 = result.digest("hex")
if (EDITOR_EXPECTED_SHA256) {
  assert.equal(sha256, EDITOR_EXPECTED_SHA256, "还原内容与冻结快照不一致")
}
const contentSha256 = content.digest("hex")
if (EDITOR_EXPECTED_CONTENT_SHA256) {
  assert.equal(contentSha256, EDITOR_EXPECTED_CONTENT_SHA256, "切换读者后的内容与冻结快照不一致")
}
console.log(JSON.stringify({ ...counts, sha256, contentSha256 }))
