"use client";

import { Edit3, Images, Trash2 } from "lucide-react";
import type { AssetItem } from "@/lib/api/asset";
import { SafeImage } from "@/components/media/managed-image";
import { DeleteMediaButton } from "@/components/media/delete-media-button";
import { useEditorHost } from "@/components/editor-host/editor-host";
import { Button } from "@/components/ui/button";
import { ScriptSourcePreview } from "@/components/dashboard/script-source-preview";
import { getAssetImagePrompt } from "@/lib/asset-image-prompt-source";
import { AppearanceUsage } from "./appearance-usage";
import { getAppearance } from "./asset-types";

export function AssetItemPreview({
  item,
  disabled,
  onEdit,
  onEditImage,
  onDeleteImage,
  isCover,
  onEditPrompt,
  onDelete,
  onGenerate,
}: {
  item: AssetItem;
  disabled: boolean;
  onEdit: () => void;
  onEditImage: () => void;
  onDeleteImage: () => Promise<void>;
  isCover: boolean;
  onEditPrompt: () => void;
  onDelete: () => void;
  onGenerate: () => void;
}) {
  const editor = useEditorHost();
  const appearance = getAppearance(item);
  const imagePrompt = getAssetImagePrompt(item);
  const coverNotice = isCover ? "主资产封面将同步清除。" : "";
  return (
    <section
      aria-label="子资产详情"
      className="flex min-w-0 flex-col gap-4 p-5"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-xs text-muted-foreground">子资产</p>
          <h3 className="mt-1 break-words text-lg font-semibold">
            {item.name || "未命名"}
          </h3>
        </div>
        <div className="flex items-center gap-2">
          <Button
            variant="outline"
            disabled={disabled}
            onClick={onEdit}
            aria-label="编辑子资产"
          >
            <Edit3 />
            编辑
          </Button>
          <Button
            variant="destructive-ghost"
            size="icon"
            disabled={disabled}
            onClick={onDelete}
            aria-label="删除子资产"
          >
            <Trash2 />
          </Button>
        </div>
      </div>
      <div className="grid min-w-0 gap-5 xl:grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)]">
        <div className="flex min-w-0 flex-col gap-3">
          <div className="flex aspect-[16/10] w-full items-center justify-center overflow-hidden rounded-lg border border-border/20 bg-background/70">
            {item.imageUrl ? (
              <SafeImage
                asset
                src={item.imageUrl}
                alt={item.name || "子资产"}
                className="h-full w-full object-contain p-3"
                fallbackType="image"
              />
            ) : (
              <div className="flex flex-col items-center gap-2 text-muted-foreground">
                <Images className="size-7 opacity-50" />
                <p className="text-sm">暂无图片</p>
              </div>
            )}
          </div>
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" onClick={onEditImage} disabled={disabled}>
              编辑图片
            </Button>
            {item.imageUrl?.startsWith("media://") && editor?.catalog.some(row => row.editorId === "fusion.art") && (
              <Button variant="outline" disabled={disabled || editor.busy || !Number.isSafeInteger(item.id)}
                onClick={() => editor.open({ subject: { kind: "assetItem", id: String(item.id), version: item.version } })}>
                图层编辑
              </Button>
            )}
            <Button variant="image" onClick={onGenerate} disabled={disabled}>
              <Images />
              生成图片
            </Button>
            {item.imageUrl && (
              <DeleteMediaButton
                media="图片"
                disabled={disabled}
                description={`确定删除“${item.name || "未命名子资产"}”的图片吗？${coverNotice}子资产、提示词和原文件会保留。`}
                onDelete={onDeleteImage}
              />
            )}
          </div>
        </div>
        <div className="flex min-w-0 flex-col gap-2">
          <h4 className="text-sm font-medium text-muted-foreground">
            外观描写
          </h4>
          <p className="whitespace-pre-wrap break-words text-sm leading-7">
            {appearance || "—"}
          </p>
        </div>
      </div>
      {editor?.policy && editor.policy.mode !== "LEGACY" && Number.isSafeInteger(item.id) && (
        <AppearanceUsage key={item.id} item={item} api={editor.api} />
      )}
      <section aria-label="生图提示词" className="flex min-w-0 flex-col gap-3 border-t border-border/20 pt-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h4 className="text-sm font-medium">生图提示词</h4>
          <Button variant="outline" onClick={onEditPrompt} disabled={disabled}>
            <Edit3 />
            编辑提示词
          </Button>
        </div>
        {imagePrompt.trim() ? (
          <div className="min-w-0 rounded-lg border border-border/20 bg-background/70 p-3">
            <ScriptSourcePreview content={imagePrompt} />
          </div>
        ) : (
          <p className="text-sm text-muted-foreground">尚未保存生图提示词。</p>
        )}
      </section>
    </section>
  );
}
