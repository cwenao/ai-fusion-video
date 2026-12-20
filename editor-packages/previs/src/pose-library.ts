// Toonflow-app 2112d7cd · characterAnimations.ts，MIT，见 ../Toonflow.LICENSE。
// 原件由工程提供，主站和服务端核对固定的 Quaternius 动作库摘要后才交给视图。
import { AnimationClip, NormalAnimationBlendMode } from "three"

type Entry = { clip: Parameters<typeof AnimationClip.parse>[0] }

export function poseLibrary(bytes: ArrayBuffer) {
  const entries: Entry[] = JSON.parse(new TextDecoder().decode(bytes)).animations
  const clips = entries.map(item => AnimationClip.parse({ ...item.clip, blendMode: NormalAnimationBlendMode }))
  for (const id of ["cc0PickUp", "cc0Interact"]) {
    const other = clips.find(clip => clip.name === id)!.clone()
    other.name = id + "Right"
    for (const track of other.tracks) {
      track.name = track.name.replace(/^(left|right)/, side => side === "left" ? "right" : "left")
      const width = track.getValueSize()
      for (let i = 0; i < track.values.length; i += width) {
        if (track.name.endsWith(".quaternion")) {
          track.values[i + 1] *= -1
          track.values[i + 2] *= -1
        } else if (track.name.endsWith(".position")) {
          track.values[i] *= -1
        }
      }
    }
    clips.push(other)
  }
  return clips
}
