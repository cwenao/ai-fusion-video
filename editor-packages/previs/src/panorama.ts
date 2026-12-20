// Toonflow 2112d7c, imageNode/src/imagePanorama.ts. See Toonflow.LICENSE.
export type PanoramaMode = "sphere" | "cylinder";

export function getPanoramaViews(mode: PanoramaMode, count: 1 | 4 | 12, yaw: number, pitch: number) {
  const startPitch = mode === "sphere" ? Math.max(-85, Math.min(85, pitch)) : 0;
  return Array.from({ length: count }, (_, index) => {
    const columns = count === 12 && mode === "cylinder" ? 12 : 4;
    const viewYaw = ((yaw + (count === 1 ? 0 : index % columns * 360 / columns)) % 360 + 360) % 360;
    const viewPitch = count === 1 ? startPitch : count === 12 && mode === "sphere" ? 45 - Math.floor(index / 4) * 45 : 0;
    return { yaw: viewYaw, pitch: viewPitch };
  });
}
