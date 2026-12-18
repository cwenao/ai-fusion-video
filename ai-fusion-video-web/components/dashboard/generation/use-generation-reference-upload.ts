import { useLayoutEffect, useRef, useState } from "react";
import { uploadGenerationReferences, type UploadTarget } from "./generation-reference-upload";
import type { SimpleAttachmentKind, SimpleAttachmentMediaType } from "./generation-types";

export function useGenerationReferenceUpload(target: (kind?: SimpleAttachmentKind) => UploadTarget) {
  const [uploading, setUploading] = useState(false);
  const latest = useRef(target);
  useLayoutEffect(() => {
    latest.current = target;
  }, [target]);

  const upload = async (files: File[], media: SimpleAttachmentMediaType, kind?: SimpleAttachmentKind) => {
    if (uploading) {
      throw new Error("正在上传参考素材，请稍后再添加");
    }
    setUploading(true);
    try {
      await uploadGenerationReferences(files, media, () => latest.current(kind));
    } finally {
      setUploading(false);
    }
  };

  return { uploading, upload };
}
