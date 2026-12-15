"use client";

import { useState } from "react";
import { ImageMinus, Loader2, VideoOff } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { toastApiError } from "@/lib/api/toast-api-error";

export function DeleteMediaButton({
  media,
  description,
  disabled,
  size = "default",
  onDelete,
}: {
  media: "图片" | "视频";
  description: string;
  disabled?: boolean;
  size?: "default" | "xs" | "icon-xs";
  onDelete: () => Promise<void>;
}) {
  const { confirm } = useConfirm();
  const [deleting, setDeleting] = useState(false);
  const label = `删除${media}`;
  const Icon = media === "视频" ? VideoOff : ImageMinus;

  async function remove() {
    const confirmed = await confirm({
      title: label,
      description,
      confirmText: "确定删除",
      variant: "destructive",
    });
    if (!confirmed) {
      return;
    }
    setDeleting(true);
    try {
      await onDelete();
      toast.success(`${media}已删除`);
    } catch (error) {
      toastApiError(error, `${label}失败`);
    } finally {
      setDeleting(false);
    }
  }

  return (
    <Button
      type="button"
      variant="destructive-ghost"
      size={size}
      title={label}
      aria-label={label}
      aria-busy={deleting}
      disabled={disabled || deleting}
      onClick={(event) => {
        event.stopPropagation();
        void remove();
      }}
    >
      {deleting ? <Loader2 className="animate-spin motion-reduce:animate-none" /> : <Icon />}
      {size !== "icon-xs" && label}
    </Button>
  );
}
