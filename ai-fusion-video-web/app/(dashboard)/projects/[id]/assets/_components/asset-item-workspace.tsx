"use client";

import { useEffect, useMemo, useRef, useState } from "react";
import { Check, Loader2, Plus, RotateCcw } from "lucide-react";
import type { AssetItem, AssetWithItems } from "@/lib/api/asset";
import { useRouter } from "next/navigation";
import { assetImagePromptHref, getAssetImagePrompt } from "@/lib/asset-image-prompt-source";
import { AssetImageGenerationDialog } from "@/components/assets/asset-image-generation-dialog";
import type { AssetImageGenerationOptions } from "@/lib/asset-image-generation";
import { uploadFile } from "@/lib/api/storage";
import { getApiErrorMessage } from "@/lib/api/api-error";
import { toastApiError } from "@/lib/api/toast-api-error";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogHeader,
  DialogTitle,
  DialogDescription,
  DialogFooter,
} from "@/components/ui/dialog";
import { DialogContent } from "@/components/shared/dialog-content";
import { DialogScrollBody } from "@/components/shared/dialog-scroll-body";
import { getAppearance, getAppearanceHints, type AssetItemDraft } from "./asset-types";
import { AssetItemImage } from "./asset-item-image";
import { AssetItemFields } from "./asset-item-fields";
import { AssetItemMessage, AssetItemSaveStatus } from "./asset-item-feedback";
import { AssetImagePromptField } from "./asset-image-prompt-field";
import { MAX_ASSET_IMAGE_PROMPT_LENGTH } from "./asset-image-prompt-context";
import { AssetItemVariantFields } from "./asset-item-variant-fields";
import { getAssetItemVariant } from "@/lib/asset-item-variant";

interface AssetItemWorkspaceProps {
  projectId: number;
  mode: "create" | "edit";
  initialSection: "details" | "image" | "prompt";
  item: AssetItem | null;
  asset: AssetWithItems;
  assetType: string;
  navigationBlockedReason?: string | null;
  parentVersion: number;
  saving: boolean;
  onUploadingChange: (uploading: boolean) => void;
  onCreate: (
    parentVersion: number,
    draft: AssetItemDraft,
    image?: AssetImageGenerationOptions,
  ) => Promise<void>;
  onSave: (
    item: AssetItem,
    draft: AssetItemDraft,
  ) => Promise<AssetItem>;
  onClose: () => void;
  onGenerate: (image: AssetImageGenerationOptions) => void;
}

export function AssetItemWorkspace({
  projectId,
  mode,
  initialSection,
  item,
  asset,
  assetType,
  navigationBlockedReason,
  parentVersion,
  saving,
  onUploadingChange,
  onCreate,
  onSave,
  onClose,
  onGenerate,
}: AssetItemWorkspaceProps) {
  const router = useRouter();
  const [open, setOpen] = useState(true);
  const [base, setBase] = useState(item);
  const [creationVersion] = useState(parentVersion);
  const initialName = base?.name || "";
  const initialAppearance = getAppearance(base);
  const initialImageUrl = base?.imageUrl || "";
  const initialImagePrompt = getAssetImagePrompt(base);
  const initialVariant = getAssetItemVariant(base?.properties ?? null);
  const [name, setName] = useState(initialName);
  const [appearance, setAppearance] = useState(initialAppearance);
  const [imageUrl, setImageUrl] = useState(initialImageUrl);
  const [imagePrompt, setImagePrompt] = useState(initialImagePrompt);
  const [variant, setVariant] = useState(initialVariant);
  const [uploading, setUploading] = useState(false);
  const [error, setError] = useState("");
  const [uploadError, setUploadError] = useState("");
  const [nameTouched, setNameTouched] = useState(false);
  const nameRef = useRef<HTMLInputElement>(null);
  const uploadButtonRef = useRef<HTMLButtonElement>(null);
  const promptRef = useRef<HTMLTextAreaElement>(null);
  const [generationOpen, setGenerationOpen] = useState(false);
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const appearanceHints = useMemo(
    () => getAppearanceHints(assetType),
    [assetType],
  );
  const dirty =
    name !== initialName ||
    appearance !== initialAppearance ||
    imageUrl !== initialImageUrl ||
    imagePrompt !== initialImagePrompt ||
    variant.timeline !== initialVariant.timeline ||
    variant.appearanceState !== initialVariant.appearanceState;
  const draft: AssetItemDraft = { name, appearance, imageUrl, imagePrompt, variant };
  const disabled = saving || uploading || !open || !name.trim() || imagePrompt.length > MAX_ASSET_IMAGE_PROMPT_LENGTH;
  const invalidName = !name.trim() && (nameTouched || mode === "edit");

  useEffect(() => {
    if (!item || !base || dirty || saving || uploading ||
      (item.version <= base.version && item.assetVersion <= base.assetVersion)) {
      return;
    }
    setBase(item);
    setName(item.name || "");
    setAppearance(getAppearance(item));
    setImageUrl(item.imageUrl || "");
    setImagePrompt(getAssetImagePrompt(item));
    setVariant(getAssetItemVariant(item.properties));
  }, [item, base, dirty, saving, uploading]);

  const upload = async (file: File) => {
    if (saving || uploading) {
      return;
    }
    if (!file.type.startsWith("image/")) {
      setUploadError("请选择图片文件");
      return;
    }

    setUploading(true);
    onUploadingChange(true);
    setUploadError("");
    try {
      setImageUrl(await uploadFile(file, "assets"));
    } catch (cause) {
      setUploadError(getApiErrorMessage(cause));
    } finally {
      setUploading(false);
      onUploadingChange(false);
    }
  };

  const appendHint = (hint: string) => {
    const token = `${hint}：`;
    setAppearance((current) => {
      if (current.includes(token)) {
        return current;
      }
      return current.trim() ? `${current.trim()}\n${token}` : token;
    });
    requestAnimationFrame(() => textareaRef.current?.focus());
  };

  const save = async () => {
    if (!base || disabled) {
      return;
    }
    setError("");
    const updated = await onSave(base, draft);
    setBase(updated);
    setName(updated.name || "");
    setAppearance(getAppearance(updated));
    setImageUrl(updated.imageUrl || "");
    setImagePrompt(getAssetImagePrompt(updated));
    setVariant(getAssetItemVariant(updated.properties));
    return updated;
  };

  const create = async (image?: AssetImageGenerationOptions) => {
    if (disabled) {
      return;
    }
    setError("");
    await onCreate(
      creationVersion,
      draft,
      image,
    );
  };

  const generate = async (image: AssetImageGenerationOptions) => {
    if (mode === "create") {
      await create(image);
      setOpen(false);
      return;
    }
    if (base && dirty) {
      await save();
    }
    onGenerate(image);
    setOpen(false);
  };

  const generationBlockedReason = imagePrompt.trim() ? undefined : "请先生成或填写生图提示词。";
  const openImageTool = async () => {
    if (!base || disabled || generationBlockedReason || navigationBlockedReason) {
      return;
    }
    try {
      const source = dirty ? await save() : base;
      if (source) {
        router.push(assetImagePromptHref(source));
      }
    } catch (cause) {
      toastApiError(cause, "无法带入生图工具");
    }
  };
  const reset = () => {
    setName(initialName);
    setAppearance(initialAppearance);
    setImageUrl(initialImageUrl);
    setImagePrompt(initialImagePrompt);
    setVariant(initialVariant);
    setError("");
    setUploadError("");
    setNameTouched(false);
    nameRef.current?.focus({ preventScroll: true });
  };

  const submit = async () => {
    if (disabled || (mode === "edit" && !dirty)) {
      return;
    }
    try {
      if (mode === "create") {
        await create();
      } else {
        await save();
      }
      setOpen(false);
    } catch (failure) {
      setError(getApiErrorMessage(failure));
    }
  };

  const focusPrompt = () => {
    promptRef.current?.scrollIntoView({ block: "nearest" });
    return promptRef.current;
  };
  const initialFocus = {
    details: nameRef,
    image: uploadButtonRef,
    prompt: focusPrompt,
  }[initialSection];

  return (
    <>
      <Dialog
        open={open}
        onOpenChange={(nextOpen) => {
          if (!saving && !uploading) {
            setOpen(nextOpen);
          }
        }}
        onOpenChangeComplete={(nextOpen) => {
          if (!nextOpen) {
            onClose();
          }
        }}
      >
        <DialogContent
          initialFocus={initialFocus}
          showCloseButton={!saving && !uploading}
          style={{ backgroundColor: "var(--background)" }}
          className="flex w-[calc(100%-2rem)] max-h-[calc(100dvh-2rem)] flex-col gap-0 overflow-hidden rounded-2xl p-0 duration-200 data-closed:duration-150 motion-reduce:animate-none sm:max-w-5xl"
        >
          <DialogHeader className="shrink-0 border-b border-border/20 p-5 pr-14">
            <DialogTitle className="text-lg font-semibold">
              {mode === "create" ? "新增子资产" : "编辑子资产"}
            </DialogTitle>
            <DialogDescription>
              {mode === "create" ? "设置名称、外观与资产图片。" : initialName}
            </DialogDescription>
          </DialogHeader>
          <form
            className="flex min-h-0 min-w-0 flex-col"
            noValidate
            onSubmit={(event) => {
              event.preventDefault();
              void submit();
            }}
          >
            <DialogScrollBody className="scroll-p-2">
              <div className="grid min-w-0 md:grid-cols-2">
                <AssetItemFields
                  name={name}
                  appearance={appearance}
                  disabled={saving || uploading}
                  invalidName={invalidName}
                  nameRef={nameRef}
                  textareaRef={textareaRef}
                  hints={appearanceHints}
                  onName={(value) => {
                    setName(value);
                    setNameTouched(true);
                  }}
                  onNameBlur={() => setNameTouched(true)}
                  onAppearance={setAppearance}
                  onHint={appendHint}
                />
                <div className="min-w-0 md:-order-1">
                  <AssetItemImage
                    uploadButtonRef={uploadButtonRef}
                    imageUrl={imageUrl}
                    name={name}
                    assetType={assetType}
                    uploading={uploading}
                    saving={saving}
                    generationDisabled={disabled || Boolean(generationBlockedReason)}
                    generationLabel={
                      mode === "create"
                        ? "创建并生图"
                        : dirty
                          ? "保存并生图"
                          : "生成图片"
                    }
                    error={uploadError}
                    onUpload={(file) => void upload(file)}
                    onRemove={() => {
                      setImageUrl("");
                      setUploadError("");
                    }}
                    onGenerate={() => setGenerationOpen(true)}
                  />
                </div>
              </div>
              <div className="flex flex-col gap-4 p-5">
                <AssetItemVariantFields value={variant} onChange={setVariant} disabled={saving || uploading} />
                <AssetImagePromptField
                  projectId={projectId}
                  asset={asset}
                  itemName={name.trim()}
                  itemType={base?.itemType ?? "variant"}
                  variant={variant}
                  value={imagePrompt}
                  disabled={saving || uploading}
                  sourceRef={promptRef}
                  onChange={setImagePrompt}
                  imageTool={base ? {
                    needsSave: dirty,
                    blockedReason: navigationBlockedReason || (!name.trim() ? "请先填写子资产名称" : undefined),
                    onOpen: openImageTool,
                  } : undefined}
                />
              </div>
            </DialogScrollBody>
            <div className="shrink-0 border-t border-border/20 bg-muted/20 px-5 py-4">
              <AssetItemMessage message={error} />
              <DialogFooter className="flex-row flex-wrap items-center justify-between gap-3 sm:justify-between">
                <AssetItemSaveStatus
                  creating={mode === "create"}
                  dirty={dirty}
                  saving={saving}
                />
                <div className="flex items-center gap-2">
                  {mode === "edit" && (
                    <Button
                      type="button"
                      variant="ghost"
                      disabled={saving || uploading || !dirty}
                      onClick={reset}
                    >
                      <RotateCcw />
                      还原
                    </Button>
                  )}
                  <Button
                    type="button"
                    variant="outline"
                    disabled={saving || uploading}
                    onClick={() => setOpen(false)}
                  >
                    取消
                  </Button>
                  <Button
                    type="submit"
                    className="min-w-20"
                    disabled={disabled || (mode === "edit" && !dirty)}
                  >
                    {saving ? (
                      <Loader2 className="animate-spin" />
                    ) : mode === "create" ? (
                      <Plus />
                    ) : (
                      <Check />
                    )}
                    {saving ? "正在保存" : mode === "create" ? "创建" : "保存"}
                  </Button>
                </div>
              </DialogFooter>
            </div>
          </form>
        </DialogContent>
      </Dialog>
      {generationOpen && (
        <AssetImageGenerationDialog
          title={mode === "create" ? "创建并生图" : "生成子资产图片"}
          description={name.trim()}
          blockedReason={generationBlockedReason}
          onClose={() => setGenerationOpen(false)}
          onConfirm={generate}
        />
      )}
    </>
  );
}
