"use client";

import { useEffect, useId, useState } from "react";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { aiModelApi, type AiModel } from "@/lib/api/ai-model";
import { generationCapabilityError } from "@/lib/generation-capabilities";

type Catalog = { models: AiModel[] } | { error: true };

export function useProjectModel(open: boolean, kind: "text" | "video") {
  const [catalog, setCatalog] = useState<Catalog>();
  const [selected, select] = useState<number>();
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (!open) {
      return;
    }
    let active = true;
    const type = kind === "video" ? 3 : 1;
    void aiModelApi.listByType(type).then((models) => {
      if (active) {
        setCatalog({
          models: models.filter((model) => model.modelType === type && model.status === 1 && !model.disabledByDeployment),
        });
      }
    }).catch(() => {
      if (active) {
        setCatalog({ error: true });
      }
    });
    return () => {
      active = false;
    };
  }, [open, kind, attempt]);

  const models = catalog && "models" in catalog ? catalog.models : [];
  const items = models.map((model) => ({
    value: model.id,
    label: model.defaultModel ? `${model.name}（系统默认）` : model.name,
    disabled: kind === "video" && !!generationCapabilityError(model),
  }));
  const defaultModel = models.find((model) => model.defaultModel);
  const model = items.find((item) => item.value === (selected ?? defaultModel?.id) && !item.disabled);
  return {
    kind,
    items,
    modelId: model?.value,
    defaultModelId: defaultModel?.id,
    loading: !catalog,
    error: catalog && "error" in catalog,
    select,
    retry: () => {
      setCatalog(undefined);
      setAttempt((current) => current + 1);
    },
  };
}

export function ProjectModelField({ choice, disabled, title }: {
  choice: ReturnType<typeof useProjectModel>;
  disabled?: boolean;
  title?: string;
}) {
  const field = useId();
  const { kind, items, modelId, loading, error } = choice;
  const name = kind === "video" ? "视频模型" : "文本模型";
  const available = items.some((item) => !item.disabled);
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <label htmlFor={field} className="text-sm font-medium">{kind === "video" ? name : "编排模型（文本）"}</label>
      <Select
        items={items.map(({ value, label }) => ({
          value,
          label: <span className="truncate" title={label}>{label}</span>,
        }))}
        value={modelId ?? null}
        disabled={disabled || !available}
        onValueChange={(value) => {
          if (value !== null) {
            choice.select(value);
          }
        }}>
        <SelectTrigger id={field} className="w-full" title={title} aria-invalid={error}>
          <SelectValue placeholder={loading ? "正在加载模型…" : `选择${name}`} />
        </SelectTrigger>
        <SelectContent>
          <SelectGroup>
            {items.map((item) => (
              <SelectItem key={item.value} value={item.value} disabled={item.disabled}>
                <span className="whitespace-normal wrap-anywhere">{item.label}</span>
                {item.disabled && <span className="shrink-0">不可用</span>}
              </SelectItem>
            ))}
          </SelectGroup>
        </SelectContent>
      </Select>
      {error && <div className="flex items-center justify-between gap-2">
        <p role="alert" className="text-sm text-destructive">{name}加载失败，请重试。</p>
        <Button type="button" variant="outline" disabled={disabled} onClick={choice.retry}>重试</Button>
      </div>}
      {!loading && !error && !available && (
        <p role="status" className="text-sm text-muted-foreground">
          {items.length === 0 ? `请先在模型设置中启用${name}。` : `暂无可用${name}，请检查模型配置。`}
        </p>
      )}
    </div>
  );
}
