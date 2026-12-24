// 监督接口返回托管媒体编号。临时播放地址由媒体组件按当前用户与空间申请。
export function managedPreviewReference(mediaId: string | null | undefined): string | null {
  const id = mediaId?.trim();
  return id ? `media://${id}` : null;
}
