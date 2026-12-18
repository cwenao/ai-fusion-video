import { uploadMedia } from "@/lib/api/media";
import type { SimpleAttachmentMediaType } from "./generation-types";

const MEDIA_LABELS = { image: "图片", video: "视频", audio: "音频" };

export interface UploadTarget {
  remaining: number;
  append: (urls: string[]) => void;
}

export async function uploadGenerationReferences(
  files: File[],
  kind: SimpleAttachmentMediaType,
  getTarget: () => UploadTarget,
) {
  const { remaining } = getTarget();
  if (files.length > remaining) {
    throw new Error(`还可添加 ${remaining} 个${MEDIA_LABELS[kind]}文件，请减少选择`);
  }
  const urls = await Promise.all(files.map((file) => uploadGenerationReference(file, kind)));
  // 上传期间可能发生调序、删除或新增，整组文件追加到最新的素材列表。
  const current = getTarget();
  if (urls.length > current.remaining) {
    throw new Error(`${MEDIA_LABELS[kind]}数量已达上限，请检查参考素材后重新添加`);
  }
  current.append(urls);
}

async function uploadGenerationReference(file: File, kind: SimpleAttachmentMediaType): Promise<string> {
  const media = await uploadMedia(file, { requestId: crypto.randomUUID() });
  if (media.content.kind.toLowerCase() !== kind) {
    throw new Error(`请选择${MEDIA_LABELS[kind]}文件`);
  }
  return `media://${media.id}`;
}
