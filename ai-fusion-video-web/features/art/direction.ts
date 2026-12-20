// 根据 Toonflow-app 2112d7cd 的 imageMultiAngle、imageLighting、imageInpaint 适配。
// Copyright (c) 2026 HBAI-Ltd. MIT，许可见 editor-packages/previs/Toonflow.LICENSE。
import type { ArtAngle, ArtDraft, ArtLight, ArtLook, Rect, Snapshot } from "@/lib/editor/types"

export const viewpoints = [
  ["正面", 0, 0], ["背面", -180, 0], ["左前", -45, 0], ["右前", 45, 0], ["左侧", -90, 0],
  ["右侧", 90, 0], ["左后", -135, 0], ["右后", 135, 0], ["俯拍", 0, 60], ["仰拍", 0, -60],
] as const

function lamp(azimuth: number, elevation: number, brightness: number, color: string): ArtLight {
  return { azimuth, elevation, brightness, color }
}

export const lights = [
  { name: "柔曝胶片", key: lamp(0, 25, 85, "#fff3dd") },
  { name: "冰蓝背光", key: lamp(0, 20, 25, "#ffffff"), rim: lamp(-180, 20, 70, "#72a7ff") },
  { name: "经典肖像", key: lamp(-45, 35, 50, "#ffffff") },
  { name: "霓虹夜色", key: lamp(90, 10, 55, "#52e5ec"), rim: lamp(-135, 15, 65, "#ff67ca") },
  { name: "暮色暖调", key: lamp(-120, 10, 65, "#ffad69"), rim: lamp(150, 10, 50, "#ffc078") },
  { name: "暗影悬疑", key: lamp(-90, 30, 15, "#ffffff") },
  { name: "金色柔光", key: lamp(-45, 15, 65, "#ffd28a") },
  { name: "冷灰银幕", key: lamp(45, 25, 40, "#b7c9db") },
]

export function newLook(crop: Rect): ArtLook {
  return { crop, camera: { azimuth: 0, elevation: 0, distance: 48, lens: 50 }, key: lights[2].key }
}

// 坐标基于原相机。X 向右，Y 向上，Z 指向原相机。镜距以十分之一单位存入工程。
export function position(angle: ArtAngle, radius = 1) {
  const a = angle.azimuth * Math.PI / 180
  const e = angle.elevation * Math.PI / 180
  return [Math.cos(e) * Math.sin(a), Math.sin(e), Math.cos(e) * Math.cos(a)]
    .map(n => {
      const coordinate = Number((radius * n).toFixed(3))
      return coordinate === 0 ? 0 : coordinate
    })
}

export function framing(camera: ArtLook["camera"]) {
  return camera.distance <= 35 ? "近景" : camera.distance >= 70 ? "远景" : "中景"
}

function lightPrompt(name: string, lamp: ArtLight) {
  const back = Math.abs(lamp.azimuth) > 90 && Math.abs(lamp.elevation) < 90
  return `${name}从 (${position(lamp).join(", ")}) 照向主体，色值 ${lamp.color}，强度 ${lamp.brightness}%。` +
    (back ? "以背光突出受光面与轮廓。" : "阴影向背离光源的方向延伸。")
}

export function lookPlan(look: ArtLook) {
  const { camera, key, rim, crop } = look
  const coordinates = position(camera, camera.distance / 10)
  const prompt = [
    `依据原图裁区 (${crop.x}, ${crop.y}, ${crop.w}, ${crop.h}) 重新取景，保留该裁区画幅。主体中心为原点，X 向右，Y 向上，Z 指向原相机。`,
    `相机从 (0, 0, 4.8) 移到 (${coordinates.join(", ")})，朝向主体中心。方位 ${camera.azimuth}°，仰角 ${camera.elevation}°，距离 ${(camera.distance / 10).toFixed(1)}，${camera.lens} mm 等效焦距，${framing(camera)}。`,
    "保持主体原有朝向、姿态、造型及场景关系，根据机位变化重建透视和遮挡。",
    Math.abs(camera.azimuth) > 90 && "还原原视角遮挡的背面细节，保留真实可见面。",
    lightPrompt("主光", key),
    rim && lightPrompt("轮廓光", rim),
    "保留材质与固有色，画面中不添加灯具、相机或文字标记。",
  ].filter(Boolean).join("\n")
  return { ...look, coordinates, prompt }
}

export function artManifest(snapshot: Snapshot, draft: ArtDraft, original: string, hasSelection: boolean) {
  const { documentId, revision, contentDigest, subject, baseRefs, media } = snapshot
  return {
    documentId, revision, contentDigest, subject, baseRefs, source: media[0], original,
    width: draft.width, height: draft.height, crop: draft.crop, distanceUnit: 0.1,
    layerFiles: snapshot.layerFiles?.map(({ sha256, width, height }) => ({
      sha256, width, height, file: "layers/" + sha256 + ".png",
    })),
    looks: draft.looks?.map(lookPlan),
    retouch: draft.retouch && (hasSelection ? {
      mode: "reference", images: [original, "guide.png"], selection: "mask.png",
      prompt: [
        "以第一张原图为基础局部重绘。第二张图用红色标明修改区域。保持原尺寸、构图和选区外内容，去掉红色标记，返回完整图片。",
        draft.retouch.prompt.trim(),
      ].join("\n"),
    } : { mode: "empty", selection: "mask.png" }),
  }
}
