import { readFileSync, readdirSync } from "node:fs"
import { createHash } from "node:crypto"

const web = "../../ai-fusion-video-web/"
export const catalogPaths = [web + "lib/editor/catalog.json", "../../ai-fusion-video/src/main/resources/editor-catalog.json"]

export function catalog() {
  const studio = web + "app/(dashboard)/projects/[id]/studio/"
  const sources = [
    ...["_components/", "production/_components/"].flatMap(folder =>
      readdirSync(studio + folder).filter(file => /[.]tsx?$/.test(file)).sort().map(file => studio + folder + file)),
    web + "app/(dashboard)/projects/[id]/storyboards/_components/video-review-dialog.tsx",
    web + "lib/api/storyboard.ts",
    web + "app/(dashboard)/settings/ai-models/_components/device-queues.tsx",
    web + "components/editor-host/record-page.tsx",
    web + "app/(dashboard)/projects/[id]/assets/_components/appearance-usage.tsx",
    web + "app/(dashboard)/projects/[id]/assets/_components/asset-item-preview.tsx",
    studio + "layout.tsx", studio + "page.tsx", studio + "production/page.tsx", web + "lib/api/production/editor.ts",
    "../../ai-fusion-video/src/main/resources/editor-models.json",
    "../offline/requirements.txt",
    "../../ai-fusion-video/src/main/resources/editor/offline_cpu.py",
    "../../ai-fusion-video/src/main/resources/editor/demucs-web.LICENSE",
    ...["names", "local-recovery", "offline-tools", "draft-memory", "dialogue", "types", "merge", "staging", "previs-package", "truman", "scene-motion", "scene-axis", "terrain", "terrain-protocol", "scene-channels", "rehearsal", "program", "performance-source", "frame"]
      .map(file => web + "lib/editor/" + file + ".ts"),
    ...["editor-host", "editor-panel", "agent-camera", "agent-picker", "performance-controls", "local-copies", "frame-exports", "frame-material", "dialogue-editor", "dialogue-player", "previs-remap", "previs-view", "previs-package", "saved-previews", "truman-view", "scene-motion", "scene-axis", "scene-space", "scene-ground", "truman-import", "share-version", "scene-route", "scene-binding", "scene-picker", "truman-player"]
      .map(file => web + "components/editor-host/" + file + ".tsx"),
    ...["editor.tsx", "brush.tsx", "looks.tsx", "look-preview.tsx", "look-render.ts", "direction.ts", "retouch.tsx", "art-files.ts", "outputs.tsx",
      "texture.tsx", "texture-preview.tsx", "texture-pixels.ts", "texture.worker.ts", "native-patch.tsx", "archive.ts", "archive-import.tsx", "layer-tools.tsx", "layer-preview.tsx", "art-view.ts",
      "ora-reader.ts", "ora-writer.ts", "ora-exchange.tsx"]
      .map(file => web + "features/art/" + file),
    web + "lib/editor/art-layers.ts", web + "lib/editor/channel.ts", web + "lib/editor/registry.ts",
    "Toonflow.LICENSE", "fflate.LICENSE", web + "package.json", web + "pnpm-lock.yaml",
  ].map(path => ({ path, sha256: createHash("sha256").update(readFileSync(path)).digest("hex") }))
  function release(id, kind, runtime, subjects, entries, features, effects, files) {
    const version = {
      "fusion.previs": "0.9.0", "fusion.art": "0.5.0", "fusion.cuts": "0.2.0",
      "fusion.writing": "0.3.0", "fusion.sequence": "0.4.0", "fusion.sound": "0.4.0",
    }[id]
    const readOnlyVersions = {
      "0.9.0": ["0.1.0", "0.2.0", "0.3.0", "0.4.0", "0.5.0", "0.6.0", "0.7.0", "0.8.0"],
      "0.5.0": ["0.1.0", "0.2.0", "0.3.0", "0.4.0"],
      "0.4.0": ["0.1.0", "0.2.0", "0.3.0"],
      "0.3.0": ["0.1.0", "0.2.0"],
      "0.2.0": ["0.1.0"],
    }[version]
    const hash = createHash("sha256")
    for (const path of files) {
      const bytes = readFileSync(path)
      if (!sources.some(source => source.path === path)) {
        sources.push({ path, sha256: createHash("sha256").update(bytes).digest("hex") })
      }
      hash.update(bytes)
    }
    return {
      editorId: id, editorVersion: version, readOnlyVersions, protocol: 1, runtime, bundleKey: id + "." + version,
      bundleSha256: hash.digest("hex"), schema: { kind, read: [1], write: 1 },
      entries, subjects, capabilities: subjects.includes("timeline") ?
        ["document.read", "draft.save", "proposal.create", "media.preview", "analysis.request"] : ["document.read", "object.read", "artifact.stage", "draft.save",
        ...(["fusion.cuts", "fusion.art", "fusion.writing"].includes(id) ? ["media.preview"] : []),
        ...(id !== "fusion.writing" ? ["analysis.request"] : []),
        ...(effects.length ? ["proposal.create"] : []),
        ...(id === "fusion.previs" ? ["ai.suggest", "scene.source"] : [])], effects, features,
    }
  }
  const production = names => names.map(name => studio + "production/_components/" + name)
  const manifest = JSON.stringify([
    release("fusion.previs", "previs", "isolated", ["storyboardScene"], ["scene", "shot", "review", "canvas"],
      ["webgl2"], ["previs.change"], ["dist/previs.js"]),
    release("fusion.cuts", "cutmap", "native", ["shot"], ["scene", "shot", "review", "canvas"],
      [], [], ["editor.tsx", "analysis.tsx", "frame-strip.tsx", "peak-index.ts", "segment-preview.tsx"].map(file => web + "features/cuts/" + file)),
    release("fusion.writing", "writing", "native", ["scriptScene"], ["script", "review", "canvas"],
      [], ["writing.change"], ["editor.tsx", "window-picker.tsx", "scene-materials.tsx"].map(file => web + "features/writing/" + file)),
    release("fusion.art", "art", "isolated", ["assetItem"], ["asset", "canvas"], [], [], ["dist/art.js"]),
    release("fusion.sequence", "sequence", "native", ["timeline"], ["scene", "review", "project"], [],
      ["sequence.arrange"], production(["delivery-desk.tsx", "sequence-preview.tsx", "preview-model.ts", "sequence-order.tsx", "delivery-history.tsx",
        "video-model.ts", "subtitle-track.tsx", "transitions.tsx", "types.ts"])),
    release("fusion.sound", "audio", "native", ["timeline"], ["scene", "review"], ["audio"],
      ["audio.mix"], production(["audio-model.ts", "sequence-preview.tsx", "preview-model.ts", "audio-tracks.tsx", "audition.tsx", "mix-preview.ts", "types.ts"])),
  ], null, 2) + "\n"
  return { manifest, sources }
}
