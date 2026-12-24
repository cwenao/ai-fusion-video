"use client";

import { useEffect, useRef, useState } from "react";
import { useUnsavedDialog } from "@/components/settings/use-unsaved-dialog";
import { StoredCredential } from "../../stored-credential";
import { storageCredentialPayload } from "@/lib/settings/form-validation";
import { storageUpdatePayload } from "@/lib/settings/storage-form";
import { Cloud, Loader2, Eye, EyeOff, TestTube2, Settings2, ChevronDown } from "lucide-react";
import { toast } from "sonner";
import { cn } from "@/lib/utils";
import { storageConfigApi, STORAGE_PROVIDER_OPTIONS, STORAGE_TYPE_OPTIONS, VOLCENGINE_TOS, type StorageConfig as StorageConfigType, type StorageConfigSaveReq } from "@/lib/api/storage";
import { Dialog, DialogHeader, DialogTitle, DialogDescription, DialogFooter, DialogClose } from "@/components/ui/dialog";
import { DialogContent } from "@/components/shared/dialog-content";
import { Select, SelectTrigger, SelectValue, SelectContent, SelectGroup, SelectItem } from "@/components/ui/select";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { getProviderOption, getProviderDefaultOptions, buildEndpoint, hasEndpointTemplate, isTemplateEndpoint, endpointPlaceholder, normalizeStorageType, normalizeStorageProvider } from "./storage-form-options";

interface StorageConfigDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  editingConfig: StorageConfigType | null;
  isFirstConfig: boolean;
  onSaved: () => void;
}

export function StorageConfigDialog({ open, onOpenChange, editingConfig, isFirstConfig, onSaved }: StorageConfigDialogProps) {
  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState(false);
  const [form, setForm] = useState<StorageConfigSaveReq>({ name: "", type: "local" });
  const [saveError, setSaveError] = useState<string | null>(null);
  const [showSecrets, setShowSecrets] = useState<Record<string, boolean>>({});
  const [endpointManual, setEndpointManual] = useState(false);
  const [showAdvanced, setShowAdvanced] = useState(false);
  const [regionError, setRegionError] = useState(false);
  const regionInput = useRef<HTMLInputElement>(null);

  const [original, setOriginal] = useState<StorageConfigSaveReq | null>(null);
  const changeOpen = useUnsavedDialog(open, !!original && JSON.stringify(form) !== JSON.stringify(original), saving, onOpenChange);

  useEffect(() => {
    if (open) {
      setSaveError(null);
      setRegionError(false);
      const initializeForm = (value: StorageConfigSaveReq) => {
        setForm(value);
        setOriginal(value);
      };
      if (editingConfig) {
        const type = normalizeStorageType(editingConfig);
        const provider = type === "s3" ? normalizeStorageProvider(editingConfig) : undefined;
        const generatedEndpoint = buildEndpoint(provider, editingConfig.region || "");
        const isManualEndpoint = type === "s3"
          && !!editingConfig.endpoint
          && (!generatedEndpoint || editingConfig.endpoint !== generatedEndpoint);
        initializeForm({
          id: editingConfig.id,
          name: editingConfig.name,
          type,
          provider,
          endpoint: editingConfig.endpoint || "",
          bucketName: editingConfig.bucketName || "",
          accessKey: "",
          secretKey: "",
          region: editingConfig.region || "",
          basePath: editingConfig.basePath || "",
          customDomain: editingConfig.customDomain || "",
          options: provider && provider !== VOLCENGINE_TOS
            ? { ...getProviderDefaultOptions(provider), ...(editingConfig.options || {}) }
            : undefined,
          isDefault: editingConfig.isDefault,
          status: editingConfig.status,
          remark: editingConfig.remark || "",
        });
        setEndpointManual(isManualEndpoint);
      } else {
        initializeForm({ name: "", type: "local", basePath: "./data/media", status: 1, isDefault: isFirstConfig });
        setEndpointManual(false);
      }
      setShowSecrets({});
      setShowAdvanced(false);
    }
  }, [open, editingConfig, isFirstConfig]);

  const updateField = <K extends keyof StorageConfigSaveReq>(key: K, value: StorageConfigSaveReq[K]) => {
    setForm(prev => ({ ...prev, [key]: value }));
    setSaveError(null);
  };

  const updateType = (type: string) => {
    setRegionError(false);
    setEndpointManual(false);
    setForm(prev => {
      if (type === "s3") {
        const provider = prev.provider || "aliyun_oss";
        const providerOption = getProviderOption(provider);
        const region = prev.region || providerOption.defaultRegion || "";
        const generatedEndpoint = buildEndpoint(provider, region);
        return {
          ...prev,
          type,
          provider,
          region,
          endpoint: generatedEndpoint,
          options: { ...getProviderDefaultOptions(provider), ...(prev.options || {}) },
          basePath: "",
        };
      }
      return {
        ...prev,
        type,
        provider: undefined,
        endpoint: "",
        bucketName: "",
        accessKey: "",
        secretKey: "",
        clearAccessKey: undefined,
        clearSecretKey: undefined,
        region: "",
        customDomain: "",
        options: undefined,
        basePath: prev.basePath || "./data/media",
      };
    });
  };

  const updateProvider = (provider: string) => {
    setRegionError(false);
    const providerOption = getProviderOption(provider);
    setEndpointManual(!providerOption.endpointTemplate);
    setForm(prev => {
      const region = provider === VOLCENGINE_TOS ? "" : prev.region || providerOption.defaultRegion || "";
      const generatedEndpoint = buildEndpoint(provider, region);
      return {
        ...prev,
        provider,
        region,
        endpoint: generatedEndpoint || "",
        options: getProviderDefaultOptions(provider),
      };
    });
  };

  const updateRegion = (region: string) => {
    setRegionError(false);
    setSaveError(null);
    setForm(prev => {
      const generatedEndpoint = buildEndpoint(prev.provider, region);
      const shouldAutoUpdate = !endpointManual && hasEndpointTemplate(prev.provider);
      const endpoint = shouldAutoUpdate ? generatedEndpoint : prev.endpoint;
      return { ...prev, region, endpoint };
    });
  };

  const setManualEndpoint = (manual: boolean) => {
    setEndpointManual(manual);
    if (!manual) {
      setForm(prev => ({ ...prev, endpoint: buildEndpoint(prev.provider, prev.region) }));
    }
  };

  const updateOptionField = <K extends keyof NonNullable<StorageConfigSaveReq["options"]>>(
    key: K,
    value: NonNullable<StorageConfigSaveReq["options"]>[K]
  ) => {
    setForm(prev => ({
      ...prev,
      options: {
        ...getProviderDefaultOptions(prev.provider),
        ...(prev.options || {}),
        [key]: value,
      },
    }));
  };

  const validateRegion = () => {
    const valid = form.provider !== VOLCENGINE_TOS || /^[a-z0-9]+(?:-[a-z0-9]+)+$/.test(form.region?.trim() ?? "");
    setRegionError(!valid);
    if (!valid) {
      regionInput.current?.focus();
    }
    return valid;
  };

  const handleSave = async () => {
    if (!form.name.trim() || !original || !validateRegion()) {
      return;
    }
    setSaveError(null);
    setSaving(true);
    try {
      if (editingConfig) {
        await storageConfigApi.update(storageUpdatePayload(storageCredentialPayload(form), original));
      } else {
        await storageConfigApi.create(storageCredentialPayload(form));
      }
      onSaved();
      onOpenChange(false);
      toast.success(editingConfig ? "存储配置已保存" : "存储配置已创建");
    } catch (err) {
      setSaveError(err instanceof Error ? err.message : "保存存储配置失败");
    } finally {
      setSaving(false);
    }
  };

  const handleTest = async () => {
    if (!validateRegion()) {
      return;
    }
    setTesting(true);
    try {
      const result = await storageConfigApi.test(storageCredentialPayload(form));
      if (result.success) {
        toast.success(result.message || "存储连接正常", {
          description: result.publicUrl,
        });
      } else {
        toast.error(result.message || "存储连接测试失败", {
          description: result.publicUrl,
        });
      }
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "存储连接测试失败");
    } finally {
      setTesting(false);
    }
  };

  const providerOption = getProviderOption(form.provider);
  const isS3 = form.type === "s3";
  const isTos = isS3 && form.provider === VOLCENGINE_TOS;
  const generatedEndpoint = buildEndpoint(form.provider, form.region);
  const endpointIsAuto = isS3 && hasEndpointTemplate(form.provider) && !endpointManual;
  const endpointStatus = isS3 && hasEndpointTemplate(form.provider)
    ? endpointIsAuto
      ? "访问端点会随地域自动更新"
      : isTemplateEndpoint(form.provider, form.region, form.endpoint)
        ? "当前访问端点与厂商模板一致"
        : "正在使用自定义访问端点，地域不会覆盖它"
    : "该厂商需要手动填写访问端点";

  return (
    <Dialog open={open} onOpenChange={changeOpen}>
      <DialogContent className="sm:max-w-xl max-h-[calc(100vh-2rem)] flex flex-col overflow-hidden">
        <DialogHeader className="shrink-0">
          <DialogTitle>{editingConfig ? "编辑存储配置" : "新建存储配置"}</DialogTitle>
          <DialogDescription>
            配置文件存储后端
          </DialogDescription>
        </DialogHeader>

        <div className="flex min-h-0 flex-col gap-4 overflow-y-auto p-2">
          {!isS3 && (editingConfig?.hasAccessKey || editingConfig?.hasSecretKey) && (
            <p className="text-sm text-destructive">保存为本地存储后，将清空访问密钥。</p>
          )}
          {/* 配置名称 */}
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="storage-name" className="text-xs text-muted-foreground">配置名称</Label>
            <Input
              placeholder="例如：本地存储 / 阿里云 OSS"
              id="storage-name" value={form.name}
              onChange={e => updateField("name", e.target.value)}
              className="text-sm"
            />
          </div>

          {/* 存储类型 */}
          <div className="flex min-w-0 flex-col gap-2">
            <Label className="text-xs text-muted-foreground">存储类型</Label>
            <Select
              value={form.type || "local"}
              onValueChange={v => updateType(v as string)}
              items={STORAGE_TYPE_OPTIONS.map(o => ({ value: o.value, label: o.label }))}
            >
              <SelectTrigger aria-label="存储类型" className="w-full text-sm">
                <SelectValue placeholder="选择存储类型" />
              </SelectTrigger>
              <SelectContent className="text-sm">
                <SelectGroup>
                  {STORAGE_TYPE_OPTIONS.map(opt => (
                    <SelectItem key={opt.value} value={opt.value} className="text-sm">
                      <div>
                        <div>{opt.label}</div>
                        <div className="text-[10px] text-muted-foreground">{opt.description}</div>
                      </div>
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>

          {isS3 && (
            <div className="flex min-w-0 flex-col gap-2">
              <Label className="text-xs text-muted-foreground">厂商</Label>
              <Select
                value={form.provider || "generic_s3"}
                onValueChange={v => updateProvider(v as string)}
                items={STORAGE_PROVIDER_OPTIONS.map(o => ({ value: o.value, label: o.label }))}
              >
                <SelectTrigger aria-label="存储厂商" className="w-full text-sm">
                  <SelectValue placeholder="选择厂商" />
                </SelectTrigger>
                <SelectContent className="text-sm">
                  <SelectGroup>
                    {STORAGE_PROVIDER_OPTIONS.map(opt => (
                      <SelectItem key={opt.value} value={opt.value} className="text-sm">
                        <div>
                          <div className="flex items-center gap-1.5">
                            <Cloud className="h-3.5 w-3.5 text-muted-foreground" />
                            {opt.label}
                          </div>
                          <div className="text-[10px] text-muted-foreground">{opt.description}</div>
                        </div>
                      </SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
          )}

          {!isS3 ? (
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="storage-basePath" className="text-xs text-muted-foreground">
                存储路径<span className="text-destructive ml-0.5">*</span>
              </Label>
              <Input id="storage-basePath"
                placeholder="./data/media"
                value={form.basePath || ""}
                onChange={e => updateField("basePath", e.target.value)}
                className="text-sm"
              />
            </div>
          ) : (
            <>
              <div className="grid gap-4 sm:grid-cols-2">
                <div className="flex min-w-0 flex-col gap-2">
                  <Label htmlFor="storage-region" className="text-xs text-muted-foreground">
                    地域 (Region){isTos && <span className="text-destructive ml-0.5">*</span>}
                  </Label>
                  <Input id="storage-region"
                    ref={regionInput}
                    required={isTos}
                    aria-invalid={regionError || undefined}
                    aria-describedby={regionError ? "storage-region-error" : undefined}
                    placeholder={isTos ? "cn-beijing" : providerOption.defaultRegion || "cn-hangzhou / ap-shanghai"}
                    value={form.region || ""}
                    onChange={e => updateRegion(e.target.value)}
                    className="text-sm"
                  />
                  {regionError && (
                    <p id="storage-region-error" className="text-xs text-destructive" role="alert">
                      填写存储桶地域，例如 cn-beijing
                    </p>
                  )}
                </div>
                <div className="flex min-w-0 flex-col gap-2">
                  <Label htmlFor="storage-bucketName" className="text-xs text-muted-foreground">
                    存储桶名称 (Bucket)<span className="text-destructive ml-0.5">*</span>
                  </Label>
                  <Input id="storage-bucketName"
                    placeholder="my-bucket"
                    value={form.bucketName || ""}
                    onChange={e => updateField("bucketName", e.target.value)}
                    className="text-sm"
                  />
                </div>
              </div>

              <div className="flex min-w-0 flex-col gap-2">
                <div className="flex items-center justify-between gap-3">
                  <Label htmlFor="storage-endpoint" className="text-xs text-muted-foreground">
                    访问端点 (Endpoint){providerOption.endpointRequired && <span className="text-destructive ml-0.5">*</span>}
                  </Label>
                  {hasEndpointTemplate(form.provider) && (
                    <button
                      type="button"
                      onClick={() => setManualEndpoint(!endpointManual)}
                      className="text-[11px] text-primary hover:text-primary/80 transition-colors"
                    >
                      {endpointManual ? "使用自动生成" : "自定义端点"}
                    </button>
                  )}
                </div>
                {endpointIsAuto ? (
                  <div className={cn(
                    "min-h-9 rounded-4xl border border-border/60 bg-muted/35 px-3 py-2",
                    "font-mono text-xs text-muted-foreground break-all"
                  )}>
                    {generatedEndpoint || "填写地域后自动生成"}
                  </div>
                ) : (
                  <Input id="storage-endpoint"
                    placeholder={endpointPlaceholder(form.provider)}
                    value={form.endpoint || ""}
                    onChange={e => updateField("endpoint", e.target.value)}
                    className="text-sm"
                  />
                )}
                <p className="text-[11px] text-muted-foreground">{endpointStatus}</p>
              </div>

              <div className="grid gap-4 sm:grid-cols-2">
                {(["accessKey", "secretKey"] as const).map(key => {
                  const access = key === "accessKey";
                  const label = access ? "访问密钥 ID" : "访问密钥 Secret";
                  const configured = access ? editingConfig?.hasAccessKey : editingConfig?.hasSecretKey;
                  const clearKey = access ? "clearAccessKey" : "clearSecretKey";
                  const disabled = saving || testing || form[clearKey];
                  return (
                    <div key={key} className="flex min-w-0 flex-col gap-2">
                      <Label htmlFor={`storage-${key}`} className="text-xs text-muted-foreground">
                        {label}
                      </Label>
                      <div className="relative">
                        <Input
                          id={`storage-${key}`}
                          type={showSecrets[key] ? "text" : "password"}
                          autoComplete="new-password"
                          placeholder={configured ? "留空保留" : `请输入${label}`}
                          disabled={disabled}
                          value={form[clearKey] ? "" : form[key] || ""}
                          onChange={e => updateField(key, e.target.value)}
                          className="pr-9 text-sm"
                        />
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon-sm"
                          disabled={disabled}
                          aria-label={`${showSecrets[key] ? "隐藏" : "显示"}${label}`}
                          aria-pressed={!!showSecrets[key]}
                          onClick={() => setShowSecrets(prev => ({ ...prev, [key]: !prev[key] }))}
                          className="absolute right-1 top-1/2 -translate-y-1/2"
                        >
                          {showSecrets[key] ? <EyeOff /> : <Eye />}
                        </Button>
                      </div>
                      <StoredCredential
                        configured={configured}
                        clear={form[clearKey]}
                        disabled={saving || testing}
                        onClear={clear => updateField(clearKey, clear || undefined)}
                      />
                    </div>
                  );
                })}
              </div>

              <div className="rounded-lg border border-border/40 bg-muted/15">
                <button
                  type="button"
                  onClick={() => setShowAdvanced(prev => !prev)}
                  className="flex w-full items-center justify-between gap-3 px-3 py-2.5 text-left"
                >
                  <span className="flex items-center gap-2 text-xs font-medium text-muted-foreground">
                    <Settings2 className="h-3.5 w-3.5" />
                    更多设置
                    {!isTos && (
                      <span className="hidden sm:inline text-[11px] font-normal text-muted-foreground/70">
                        默认即可，兼容异常或自建 S3 时再修改
                      </span>
                    )}
                  </span>
                  <ChevronDown className={cn(
                    "h-3.5 w-3.5 text-muted-foreground transition-transform",
                    showAdvanced && "rotate-180"
                  )} />
                </button>
                {showAdvanced && (
                  <div className="space-y-3 border-t border-border/40 p-3">
                    <div className="grid gap-4 sm:grid-cols-2">
                      <div className="flex min-w-0 flex-col gap-2">
                        <Label htmlFor="storage-basePath" className="text-xs text-muted-foreground">对象路径前缀</Label>
                        <Input id="storage-basePath"
                          placeholder="ai-fusion/（可选）"
                          value={form.basePath || ""}
                          onChange={e => updateField("basePath", e.target.value)}
                          className="text-sm"
                        />
                      </div>
                      <div className="flex min-w-0 flex-col gap-2">
                        <Label htmlFor="storage-customDomain" className="text-xs text-muted-foreground">公开域名/CDN</Label>
                        <Input id="storage-customDomain"
                          placeholder="https://cdn.example.com（可选）"
                          value={form.customDomain || ""}
                          onChange={e => updateField("customDomain", e.target.value)}
                          className="text-sm"
                        />
                      </div>
                    </div>
                    {!isTos && (
                      <>
                        <div className="grid gap-3 sm:grid-cols-2">
                          <label className="flex items-center justify-between gap-3 cursor-pointer select-none rounded-lg bg-muted/20 px-3 py-2">
                            <span className="text-xs text-muted-foreground">路径样式访问 (Path-style Access)</span>
                            <Checkbox
                              checked={!!form.options?.pathStyleAccessEnabled}
                              onCheckedChange={(checked) => updateOptionField("pathStyleAccessEnabled", !!checked)}
                            />
                          </label>
                          <label className="flex items-center justify-between gap-3 cursor-pointer select-none rounded-lg bg-muted/20 px-3 py-2">
                            <span className="text-xs text-muted-foreground">分块编码 (Chunked Encoding)</span>
                            <Checkbox
                              checked={!!form.options?.chunkedEncodingEnabled}
                              onCheckedChange={(checked) => updateOptionField("chunkedEncodingEnabled", !!checked)}
                            />
                          </label>
                        </div>
                        <div className="flex min-w-0 flex-col gap-2">
                          <Label htmlFor="storage-signingRegion" className="text-xs text-muted-foreground">签名地域 (Signing Region)</Label>
                          <Input id="storage-signingRegion"
                            placeholder={form.region || providerOption.defaultRegion || "us-east-1"}
                            value={form.options?.signingRegion || ""}
                            onChange={e => updateOptionField("signingRegion", e.target.value)}
                            className="text-sm"
                          />
                        </div>
                      </>
                    )}
                  </div>
                )}
              </div>
            </>
          )}

          {/* 备注 */}
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="storage-remark" className="text-xs text-muted-foreground">备注</Label>
            <Input id="storage-remark"
              placeholder="可选备注信息"
              value={form.remark || ""}
              onChange={e => updateField("remark", e.target.value)}
              className="text-sm"
            />
          </div>
        </div>

        {saveError && <p role="alert" className="shrink-0 text-sm text-destructive">{saveError}</p>}
        <DialogFooter className="shrink-0 sm:justify-between">
          <Button
            variant="outline"
            size="sm"
            onClick={handleTest}
            disabled={testing || saving || !form.name.trim()}
          >
            {testing ? <Loader2 className="h-3.5 w-3.5 animate-spin mr-1.5" /> : <TestTube2 className="h-3.5 w-3.5 mr-1.5" />}
            测试连接
          </Button>
          <div className="flex items-center justify-end gap-2">
            <DialogClose render={<Button variant="outline" size="sm" />}>
              取消
            </DialogClose>
            <Button size="sm" onClick={handleSave} disabled={saving || testing || !form.name.trim()}>
              {saving && <Loader2 className="h-3.5 w-3.5 animate-spin mr-1.5" />}
              {editingConfig ? "保存" : "创建"}
            </Button>
          </div>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
