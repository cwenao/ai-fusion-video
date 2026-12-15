"use client";

import { useCommandRequestKey } from "@/hooks/use-command-request-key";
import { getApiErrorStatus } from "@/lib/api/api-error";
import { assetApi, type AssetItem, type AssetItemUpdateReq } from "@/lib/api/asset";
import { assetItemProperties, type AssetItemDraft } from "./asset-types";

export function useAssetItemUpdate(
  setSaving: (saving: boolean) => void,
  refresh: () => Promise<void>,
) {
  const requests = useCommandRequestKey();

  async function updateItem(data: AssetItemUpdateReq) {
    setSaving(true);
    try {
      const updated = await assetApi.updateItem(data, requests.forPayload(data));
      requests.clear();
      await refresh();
      return updated;
    } catch (error) {
      if (getApiErrorStatus(error) === 409) {
        await refresh();
      }
      throw error;
    } finally {
      setSaving(false);
    }
  }

  async function saveItem(item: AssetItem, draft: AssetItemDraft) {
    if (!draft.name.trim()) {
      throw new Error("名称不能为空");
    }
    const imageUrl = draft.imageUrl.trim();
    const properties = assetItemProperties(item.properties, draft);
    const data: AssetItemUpdateReq = {
      id: item.id,
      version: item.version,
      assetVersion: item.assetVersion,
      name: draft.name.trim(),
      properties,
    };
    if (imageUrl !== (item.imageUrl ?? "")) {
      data.imageUrl = imageUrl || null;
      data.thumbnailUrl = null;
      delete properties.thumbnailUrl;
    }
    return updateItem(data);
  }

  async function deleteImage(item: AssetItem) {
    await updateItem({
      id: item.id,
      version: item.version,
      assetVersion: item.assetVersion,
      imageUrl: null,
      thumbnailUrl: null,
      propertyChanges: item.properties?.thumbnailUrl ? { thumbnailUrl: null } : undefined,
    });
  }

  return { saveItem, deleteImage };
}
