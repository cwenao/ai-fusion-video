type Session = {
  input: MessageEvent["data"]
  port: MessagePort
  instanceId: string
  send: (type: string, value?: unknown) => void
}

const supported = {
  previs: ["dialogue", "scene", "axis", "clearance", "terrain", "contacts", "placed", "move", "capture", "frame", "captureFailed"],
  art: ["layers", "rect", "stroke"],
}

export function connect(editor: keyof typeof supported, start: (session: Session) => void) {
  const host = document.querySelector<HTMLMetaElement>('meta[name="host"]')!.content
  let challenge: string
  let instanceId: string

  function receive(event: MessageEvent) {
    if (event.origin !== host || event.source !== parent || event.data?.protocol !== 1) {
      return
    }
    const input = event.data
    if (input.type === "challenge" && !challenge) {
      challenge = input.challenge
      instanceId = input.instanceId
      parent.postMessage({
        protocol: 1, instanceId, challenge, type: "ready", editor, actions: supported[editor],
        bundle: location.pathname.slice(1, -1),
      }, host)
      return
    }
    if (!challenge || input.type !== "connect" || input.challenge !== challenge ||
        input.instanceId !== instanceId || event.ports.length !== 1) {
      return
    }
    window.removeEventListener("message", receive)
    const port = event.ports[0]
    const view = editor === "art" ? "art" : input.world ? "world" : input.dialogue ? "dialogue" : "stage"
    if (input.view !== view || !Array.isArray(input.actions) ||
        input.actions.some((action: string) => !supported[editor].includes(action))) {
      port.close()
      return
    }
    let seq = 0
    const send = (type: string, value?: unknown) => {
      if (type === "mounted") {
        value = input.actions
      } else if (type !== "error" && !input.actions.includes(type)) {
        type = "error"
        value = undefined
      }
      port.postMessage({ protocol: 1, instanceId, seq: ++seq, type, value })
    }
    const failed = () => send("error")
    window.addEventListener("error", failed, { once: true })
    window.addEventListener("unhandledrejection", failed, { once: true })
    port.onmessageerror = failed
    start({ input, port, instanceId, send })
  }
  window.addEventListener("message", receive)
}
