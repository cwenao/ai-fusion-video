import { frameOrigin } from "./registry"

type View = "art" | "dialogue" | "world" | "stage"
type Input = { editable: boolean; [key: string]: unknown }

const actions: Record<View, { read: string[]; edit: string[] }> = {
  art: { read: ["layers"], edit: ["rect", "stroke"] },
  dialogue: { read: ["dialogue"], edit: [] },
  world: { read: ["scene", "axis", "clearance", "terrain", "contacts"], edit: ["placed", "capture", "frame", "captureFailed"] },
  stage: { read: [], edit: ["move", "capture", "frame", "captureFailed"] },
}

function messages(view: View, editable: boolean) {
  const { read, edit } = actions[view]
  return editable ? [...read, ...edit] : read
}

export function openChannel(
  root: HTMLElement, bundle: string, title: string, view: View, initial: Input, mounted: () => void,
  receiveMessage: (message: MessageEvent["data"], fail: () => void) => void,
  cleanup: () => void, onError: () => void,
) {
  const origin = frameOrigin()
  const allowed = messages(view, initial.editable)
  const expected = view === "art" ? "art" : "previs"
  const frame = document.createElement("iframe")
  frame.title = title
  frame.sandbox.add("allow-scripts", "allow-same-origin")
  frame.referrerPolicy = "no-referrer"
  frame.className = "size-full border-0"
  const instanceId = crypto.randomUUID()
  const challenge = crypto.randomUUID()
  let port: MessagePort | undefined
  let seq = 0
  let loaded = false
  let disposed = false
  let outgoing = 0
  const timeout = window.setTimeout(() => fail("timeout"), 12000)
  function dispose() {
    if (disposed) {
      return
    }
    disposed = true
    window.clearTimeout(timeout)
    window.removeEventListener("message", receive)
    cleanup()
    if (port) {
      port.onmessage = null
      port.onmessageerror = null
      port.close()
    }
    frame.onload = null
    frame.remove()
  }
  function fail(reason = "message") {
    if (!disposed) {
      dispose()
      window.dispatchEvent(new CustomEvent("fusion:editor-error", { detail: { view, reason } }))
      onError()
    }
  }
  function receive(event: MessageEvent) {
    const data = event.data
    if (disposed || port || !loaded || event.source !== frame.contentWindow || event.origin !== origin ||
        data?.type !== "ready" || data.protocol !== 1 || data.challenge !== challenge || data.instanceId !== instanceId) {
      return
    }
    if (data.bundle !== bundle || data.editor !== expected || !Array.isArray(data.actions) ||
        data.actions.length > 16 || !allowed.every(action => data.actions.includes(action))) {
      fail("capability")
      return
    }
    window.removeEventListener("message", receive)
    const channel = new MessageChannel()
    port = channel.port1
    port.onmessageerror = () => fail("decode")
    port.onmessage = event => {
      const msg = event.data
      if (disposed || msg?.protocol !== 1 || msg?.instanceId !== instanceId || msg.seq !== seq + 1) {
        fail()
        return
      }
      seq++
      if (seq === 1) {
        if (msg.type !== "mounted" || !Array.isArray(msg.value) ||
            msg.value.length !== allowed.length || !allowed.every((action, i) => msg.value[i] === action)) {
          fail()
          return
        }
        window.clearTimeout(timeout)
        mounted()
        return
      }
      if (!allowed.includes(msg.type) || Object.keys(msg).length !== 5) {
        fail(msg.type === "error" ? "renderer" : "action")
        return
      }
      try {
        receiveMessage(msg, fail)
      } catch {
        fail("payload")
      }
    }
    frame.contentWindow!.postMessage({
      ...initial, protocol: 1, instanceId, challenge, type: "connect", view, actions: allowed,
    }, origin, [channel.port2])
  }
  window.addEventListener("message", receive)
  frame.onload = () => {
    if (loaded) {
      fail("navigation")
      return
    }
    loaded = true
    frame.contentWindow!.postMessage({ protocol: 1, instanceId, challenge, type: "challenge" }, origin)
  }
  frame.src = origin + "/" + bundle + "/"
  root.append(frame)
  return {
    dispose, fail,
    connected: () => !disposed && seq > 0,
    send(payload: { type: string; seq: number; [key: string]: unknown }) {
      if (disposed || !port || !allowed.includes(payload.type) || payload.seq !== outgoing + 1) {
        fail("request")
        return
      }
      outgoing++
      try {
        port.postMessage({ ...payload, protocol: 1, instanceId })
      } catch {
        fail("encode")
      }
    },
  }
}
