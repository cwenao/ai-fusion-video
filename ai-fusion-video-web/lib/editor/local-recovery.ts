import { attachImages, bitmap, checkCapacity, imageDigest, layerImages } from "./art-layers"
import type { Draft, Snapshot } from "./types"

export type Access = { bucket: string; key: CryptoKey }
export type Copy = { slot: string; bucket: string; modified: number; revision: number; token: string }
type Stored = Copy & { iv: Uint8Array<ArrayBuffer>; content: ArrayBuffer }
export type Grant = { enabled: false } | { enabled: true; bucket: string; key: string }
export type SavedDraft = {
  value: Draft; digest: string; shot: string; timeMs: number; operation: string
}
type Header = SavedDraft & { images: [string, number][] }

const encoder = new TextEncoder()
const retention = 24 * 60 * 60 * 1000
const maxJson = 8 * 1024 * 1024
const maxFile = 32 * 1024 * 1024

export async function accessKey(grant: Extract<Grant, { enabled: true }>): Promise<Access> {
  const raw = Uint8Array.from(atob(grant.key), char => char.charCodeAt(0))
  try {
    const key = await crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["encrypt", "decrypt"])
    return { bucket: grant.bucket, key }
  } finally {
    raw.fill(0)
  }
}

function parameters(row: Copy, iv: Uint8Array<ArrayBuffer>) {
  const aad = [1, row.bucket, row.slot, row.token, row.modified, row.revision]
  return { name: "AES-GCM", iv, additionalData: encoder.encode(JSON.stringify(aad)) }
}

// 正文仅引用图层摘要。只保存本次新增的 PNG，已有图层和预演模型重新登录后由原修订授权读取。
export async function seal(access: Access, slot: string, snapshot: Snapshot, draft: SavedDraft): Promise<Stored> {
  const header: Header = { ...draft, images: [] }
  const parts: Blob[] = []
  if ("layers" in draft.value) {
    const images = layerImages(draft.value)
    checkCapacity(images)
    for (const [sha, image] of images) {
      if (!snapshot.layerFiles?.some(layer => layer.sha256 === sha)) {
        header.images.push([sha, image.blob.size])
        parts.push(image.blob)
      }
    }
  }
  const json = encoder.encode(JSON.stringify(header))
  if (json.length > maxJson) {
    throw new Error("草稿过大，请精简后保存")
  }
  const size = new ArrayBuffer(4)
  new DataView(size).setUint32(0, json.length)
  const body = await new Blob([size, json, ...parts]).arrayBuffer()
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const copy = {
    slot, bucket: access.bucket, revision: snapshot.revision, modified: Date.now(), token: crypto.randomUUID(),
  }
  const content = await crypto.subtle.encrypt(parameters(copy, iv), access.key, body)
  return { ...copy, iv, content }
}

export async function unseal(access: Access, row: Stored, snapshot: Snapshot, base: Draft): Promise<SavedDraft> {
  if (access.bucket !== row.bucket || row.revision !== snapshot.revision || row.modified <= Date.now() - retention ||
      row.content.byteLength > maxJson + maxFile + 20) {
    throw new Error("此副本已过期或不属于当前版本")
  }
  const body = await crypto.subtle.decrypt(parameters(row, row.iv), access.key, row.content)
  const length = new DataView(body).getUint32(0)
  const end = 4 + length
  if (length > maxJson || end > body.byteLength) {
    throw new Error("本地副本不完整")
  }
  const header: Header = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(new Uint8Array(body, 4, length)))
  const { value, images, digest } = header
  if (digest !== snapshot.contentDigest || value.schema !== base.schema ||
      ("layers" in value) !== ("layers" in base) || ("shots" in value) !== ("shots" in base) ||
      ("lines" in value) !== ("lines" in base) || ("marks" in value) !== ("marks" in base)) {
    throw new Error("本地副本与原修订不匹配")
  }
  let offset = end
  if ("layers" in value && "layers" in base) {
    const files = layerImages(base)
    for (const [sha, count] of images) {
      const bytes = new Uint8Array(body, offset, count)
      if (await imageDigest(bytes) !== sha) {
        throw new Error("未能核对本地图层")
      }
      files.set(sha, bitmap(bytes))
      offset += count
    }
    attachImages(value, files)
    checkCapacity(layerImages(value))
  }
  if (offset !== body.byteLength) {
    throw new Error("本地副本包含未知附件")
  }
  return header
}

const store = "encrypted"

function transaction<T>(action: (rows: IDBObjectStore, save: (value: T) => void) => void): Promise<T> {
  return new Promise((resolve, reject) => {
    const open = indexedDB.open("fusion-editor-recovery", 1)
    open.onupgradeneeded = () => {
      const rows = open.result.createObjectStore(store, { keyPath: "slot" })
      rows.createIndex("bucket", "bucket")
      rows.createIndex("modified", "modified")
    }
    open.onerror = () => reject(open.error)
    open.onsuccess = () => {
      const db = open.result
      let result: T
      try {
        const tx = db.transaction(store, "readwrite")
        tx.oncomplete = () => resolve(result)
        tx.onabort = () => reject(tx.error)
        action(tx.objectStore(store), value => {
          result = value
        })
      } catch (error) {
        reject(error)
      } finally {
        db.close()
      }
    }
  })
}

export function listCopies(bucket: string, own: string) {
  return transaction<Copy[]>((rows, save) => {
    const cutoff = Date.now() - retention
    const expired = rows.index("modified").openKeyCursor(IDBKeyRange.upperBound(cutoff))
    expired.onsuccess = () => {
      const cursor = expired.result
      if (cursor) {
        rows.delete(cursor.primaryKey)
        cursor.continue()
      }
    }
    const result: Copy[] = []
    const query = rows.index("bucket").openCursor(IDBKeyRange.only(bucket))
    query.onsuccess = () => {
      const cursor = query.result
      if (!cursor) {
        save(result.sort((a, b) => b.modified - a.modified))
        return
      }
      const { slot, modified, revision, token } = cursor.value as Stored
      if (slot !== own && modified > cutoff) {
        result.push({ slot, bucket, modified, revision, token })
      }
      cursor.continue()
    }
  })
}

export function persist(row: Stored) {
  return transaction<void>(rows => {
    rows.put(row)
  })
}

export function discard(slot: string, token?: string) {
  return transaction<void>(rows => {
    if (!token) {
      rows.delete(slot)
      return
    }
    const request = rows.get(slot)
    request.onsuccess = () => {
      if (request.result?.token === token) {
        rows.delete(slot)
      }
    }
  })
}

export async function loadCopy(copy: Copy) {
  const row = await transaction<Stored | undefined>((rows, save) => {
    const request = rows.get(copy.slot)
    request.onsuccess = () => save(request.result)
  })
  if (!row || row.token !== copy.token || row.bucket !== copy.bucket) {
    throw new Error("副本已更新或清除，请重新打开工程")
  }
  return row
}
