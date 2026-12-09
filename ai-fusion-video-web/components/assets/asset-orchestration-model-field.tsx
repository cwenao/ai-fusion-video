"use client";

import { useEffect, useId, useState } from "react";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { aiModelApi, type AiModel } from "@/lib/api/ai-model";
import { getApiErrorMessage } from "@/lib/api/api-error";

type Catalog = { models: AiModel[] } | { error: string };

export function useAssetOrchestrationModel(open: boolean) {
  const [catalog, setCatalog] = useState<Catalog>();
  const [selected, select] = useState<number>();
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (!open) {
      return;
    }
    let active = true;
    void aiModelApi.listByType(1).then((models) => {
      if (active) {
        setCatalog({ models: models.filter((model) => model.status === 1) });
      }
    }).catch((cause: unknown) => {
      if (active) {
        setCatalog({ error: getApiErrorMessage(cause) });
      }
    });
    return () => {
      active = false;
    };
  }, [open, attempt]);

  const models = catalog && "models" in catalog ? catalog.models : [];
  const model = selected === undefined
    ? models.find((entry) => entry.defaultModel)
    : models.find((entry) => entry.id === selected);
  return {
    models,
    modelId: model?.id,
    loading: !catalog,
    error: catalog && "error" in catalog ? catalog.error : undefined,
    select,
    retry: () => {
      setCatalog(undefined);
      setAttempt((current) => current + 1);
    },
  };
}

export function AssetOrchestrationModelField({ choice, disabled }: {
  choice: ReturnType<typeof useAssetOrchestrationModel>;
  disabled?: boolean;
}) {
  const field = useId();
  const { models, modelId, loading, error } = choice;
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <label htmlFor={field} className="text-sm font-medium">编排模型（文本）</label>
      <Select items={models.map(({ id, name }) => ({ value: String(id), label: name }))}
        value={modelId === undefined ? null : String(modelId)}
        disabled={disabled || models.length === 0}
        onValueChange={(value) => {
          if (value !== null) {
            choice.select(Number(value));
          }
        }}>
        <SelectTrigger id={field} className="w-full" title="用于安排子资产的生成顺序和参考图">
          <SelectValue placeholder={loading ? "正在加载模型…" : "选择文本模型"} />
        </SelectTrigger>
        <SelectContent>
          <SelectGroup>
            {models.map(({ id, name }) => <SelectItem key={id} value={String(id)}>{name}</SelectItem>)}
          </SelectGroup>
        </SelectContent>
      </Select>
      {error && <div className="flex items-center justify-between gap-2">
        <p role="alert" className="text-sm text-destructive">{error}</p>
        <Button type="button" variant="outline" disabled={disabled} onClick={choice.retry}>重试</Button>
      </div>}
      {!loading && !error && models.length === 0 && (
        <p role="status" className="text-sm text-muted-foreground">请先在模型设置中启用文本模型。</p>
      )}
    </div>
  );
}
