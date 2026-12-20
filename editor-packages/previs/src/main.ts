import { createApp, h, onMounted, onUnmounted, ref } from "vue"
import { CaptionError, reviewOverlay } from "./review"
import { openWorld } from "./truman"
import { mountStage } from "./viewport"
import { connect } from "./connect"

connect("previs", ({ input, port, instanceId, send }) => {
  if (input.dialogue) {
    const { cameras, actors } = input.dialogue
    const root = document.createElement("div")
    root.id = "stage"
    document.querySelector("#root")!.append(root)
    const fail = () => send("error")
    const stage = mountStage(root, false, fail, fail)
    let request = 0
    port.onmessage = ({ data }) => {
      if (data?.instanceId !== instanceId || data.protocol !== 1 || data.seq !== ++request ||
          data.type !== "dialogue" || !Number.isInteger(data.camera) || !cameras[data.camera]) {
        fail()
        return
      }
      stage.dialogue(cameras[data.camera], actors)
    }
    window.addEventListener("pagehide", () => {
      stage.dispose()
      port.close()
    }, { once: true })
    send("mounted")
    return
  }
  if (input.world) {
    void openWorld(input.world, port, instanceId, send, input.editable)
    return
  }
  const app = createApp({
    setup() {
      const root = ref<HTMLElement>()
      const angle = ref("")
      let stage: ReturnType<typeof mountStage>
      const staged = input.point.staging
      let index = staged ? staged.view : 4
      const originalView = ref(true)
      const recording = ref(false)
      const shotId = input.shotId
      let revision = 0
      const turn = (delta: number) => {
        index = (index + delta + 12) % 12
        originalView.value = !staged || index === staged.view
        angle.value = stage.orbit(index, staged ? "cylinder" : "sphere")
      }
      onMounted(() => {
        stage = mountStage(root.value!, input.editable, point => send("move", { shotId, point }), () => send("error"))
        stage.set(input.point)
        turn(0)
        port.onmessage = async ({ data }) => {
          if (data?.instanceId !== instanceId || data.protocol !== 1 || data.seq !== ++revision ||
              data.type !== "capture" || data.shotId !== shotId || !input.editable ||
              recording.value || !["KEYFRAME", "FOUR_VIEWS", "MOTION", "REVIEW"].includes(data.purpose)) {
            send("error")
            return
          }
          try {
            if (data.purpose === "MOTION" || data.purpose === "REVIEW") {
              recording.value = true
              const overlay = data.purpose === "REVIEW" ? reviewOverlay(shotId, data.action, data.durationMs) : undefined
              const blob = await stage.motion(data.point, data.durationMs, overlay)
              send("frame", { request: data.seq, shotId, blob })
              return
            }
            stage.capture(data.purpose, data.point).toBlob(blob => {
              send("frame", { request: data.seq, shotId, blob })
            }, "image/png")
          } catch (error) {
            send("captureFailed", { request: data.seq, shotId, caption: error instanceof CaptionError })
          } finally {
            recording.value = false
          }
        }
        send("mounted")
      })
      onUnmounted(() => {
        stage?.dispose()
        port.close()
      })
      return () => [
        h("div", { id: "stage", ref: root }),
        !recording.value && h("nav", [
          h("button", { onClick: () => turn(-1), "aria-label": "上个视角" }, "‹"),
          h("span", angle.value),
          !originalView.value && h("button", {
            onClick: () => turn(staged.view - index), "aria-label": "返回已排机位",
          }, "↺"),
          h("button", { onClick: () => turn(1), "aria-label": "下个视角" }, "›"),
        ]),
      ]
    },
  })
  app.config.errorHandler = () => send("error")
  app.mount("#root")
  window.addEventListener("pagehide", () => app.unmount(), { once: true })
})
