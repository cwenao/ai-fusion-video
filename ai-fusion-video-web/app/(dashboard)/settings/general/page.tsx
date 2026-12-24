"use client";

import { useState, useEffect } from "react";
import { Save, Loader2, RefreshCw } from "lucide-react";
import { motion } from "framer-motion";
import { getApiBaseUrl, http } from "@/lib/api/client";
import { getApiErrorMessage } from "@/lib/api/api-error";
import { toast } from "sonner";
import { invalidateAssistantModels } from "@/components/dashboard/assistant/catalog-cache";
import { Button } from "@/components/ui/button";
import { httpAddressIssue } from "@/lib/settings/form-validation";
import { useAuthStore } from "@/lib/store/auth-store";
import { containerVariants, itemVariants, settingsTypography } from "../_shared";
import { changedSettings, emptyConfigs, normalizePublicUrl, type SystemConfigItem } from "./_components/general-settings-types";
import { GeneralConfigurationForm } from "./_components/general-configuration-form";
import { VersionSettings } from "./_components/version-settings";

export default function GeneralSettingsPage() {
  const currentUser = useAuthStore((state) => state.user);
  const isAdmin = currentUser?.roles?.includes("admin") ?? false;
  const [hasMailPassword, setHasMailPassword] = useState(false);
  const [clearMailPassword, setClearMailPassword] = useState(false);
  const [configs, setConfigs] = useState(emptyConfigs);
  const [original, setOriginal] = useState(emptyConfigs);
  const [localAgentLocked, setLocalAgentLocked] = useState(false);
  const [loadingConfigs, setLoadingConfigs] = useState(true);
  const [saving, setSaving] = useState(false);
  const [configError, setConfigError] = useState<string | null>(null);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [configRetry, setConfigRetry] = useState(0);
  const [separatePublicOrigins, setSeparatePublicOrigins] = useState(false);

  useEffect(() => {
    let cancelled = false;

    (async () => {
      try {
        setLoadingConfigs(true);
        setConfigError(null);
        const configResult = await http.get<never, SystemConfigItem[]>(
          "/api/system/config"
        );
        if (cancelled) {
          return;
        }

        const agent = configResult.find((item) => item.configKey === "local_agent_enabled");
        if (!agent || !["true", "false"].includes(agent.configValue)) {
          throw new Error("无法读取本地 Agent 发现设置，请检查后端版本并重试");
        }
        setLocalAgentLocked(agent.readOnly);
        setHasMailPassword(!!configResult.find((item) => item.configKey === "mail_password")?.hasSecret);
        setClearMailPassword(false);
        const map: Record<string, string> = {};
        configResult.forEach((c) => {
          map[c.configKey] = c.configValue || "";
        });
        const stored = {
          site_base_url: map.site_base_url || "",
          resource_base_url: map.resource_base_url || "",
          local_agent_enabled: agent.configValue === "true",
          allow_register: map.allow_register === "true",
          mail_smtp_host: map.mail_smtp_host || "",
          mail_smtp_port: map.mail_smtp_port || "",
          mail_username: map.mail_username || "",
          mail_password: "",
          mail_ssl: map.mail_ssl === "true",
          mail_from: map.mail_from || "",
        };
        const detectedSiteUrl = normalizePublicUrl(window.location.origin);
        const detectedResourceUrl = normalizePublicUrl(
          getApiBaseUrl() || detectedSiteUrl,
        );
        const loaded = {
          ...stored,
          site_base_url: stored.site_base_url
            ? stored.site_base_url
            : detectedSiteUrl,
          resource_base_url: stored.resource_base_url
            ? stored.resource_base_url
            : detectedResourceUrl,
        };
        setSeparatePublicOrigins(
          normalizePublicUrl(loaded.site_base_url) !==
            normalizePublicUrl(loaded.resource_base_url),
        );
        setConfigs(loaded);
        setOriginal(stored);
      } catch (err) {
        if (!cancelled) {
          setConfigError(getApiErrorMessage(err));
        }
      } finally {
        if (!cancelled) {
          setLoadingConfigs(false);
        }
      }
    })();

    return () => {
      cancelled = true;
    };
  }, [configRetry]);

  useEffect(() => {
    if (!loadingConfigs && !configError && window.location.hash === "#local-agent") {
      const section = document.getElementById("local-agent");
      section?.scrollIntoView({ block: "nearest" });
      document.getElementById("local_agent_enabled")?.focus({ preventScroll: true });
    }
  }, [loadingConfigs, configError]);

  const normalizedConfigs = {
    ...configs,
    site_base_url: normalizePublicUrl(configs.site_base_url),
    resource_base_url: normalizePublicUrl(configs.resource_base_url),
  };
  const changes = changedSettings(normalizedConfigs, original);
  if (clearMailPassword) {
    delete changes.mail_password;
  }
  const hasChanges = clearMailPassword || Object.keys(changes).length > 0;

  const handleSave = async () => {
    if (!isAdmin || loadingConfigs || configError || saving || !hasChanges) {
      return;
    }
    for (const [label, value] of [["公网访问地址", configs.site_base_url], ["后端资源地址", configs.resource_base_url]]) {
      const error = value.trim() ? httpAddressIssue(value, label) : null;
      if (error) {
        setSaveError(error);
        return;
      }
    }
    if (configs.mail_smtp_port?.trim() && (!Number.isInteger(Number(configs.mail_smtp_port)) || Number(configs.mail_smtp_port) < 1 || Number(configs.mail_smtp_port) > 65535)) {
      setSaveError("SMTP 端口需为 1–65535 的整数。");
      document.getElementById("mail_smtp_port")?.focus();
      return;
    }
    setSaveError(null);
    setSaving(true);
    try {
      await http.put("/api/system/config", changes, {
        params: clearMailPassword ? { clearSecrets: "mail_password" } : undefined,
      });
      if ("local_agent_enabled" in changes) {
        invalidateAssistantModels();
      }
      setHasMailPassword(!clearMailPassword && (hasMailPassword || !!changes.mail_password));
      setClearMailPassword(false);
      const saved = { ...normalizedConfigs, mail_password: "" };
      setConfigs(saved);
      setOriginal(saved);
      toast.success("通用设置已保存");
    } catch (err) {
      setSaveError(getApiErrorMessage(err));
    } finally {
      setSaving(false);
    }
  };

  return (
    <motion.div
      className="w-full"
      onChange={() => setSaveError(null)}
      variants={containerVariants}
      initial={false}
      animate="visible"
    >
      {/* 标题 */}
      <motion.div variants={itemVariants} className="mb-8">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h1 className={settingsTypography.pageTitle}>通用设置</h1>
            <p className={settingsTypography.pageDescription}>
              管理系统全局参数
            </p>
            {!isAdmin ? (
              <p className="text-xs text-amber-600 mt-2">
                当前账号只能查看系统设置，只有管理员可以修改。
              </p>
            ) : null}
          </div>
          <div className="flex items-center gap-2">
            {isAdmin && !loadingConfigs && !configError && (
              <span className="text-xs text-muted-foreground" role="status">
                {hasChanges ? "有未保存的配置" : "已保存"}
              </span>
            )}
            <Button
              onClick={handleSave}
              disabled={!isAdmin || !hasChanges || saving || loadingConfigs || !!configError}
            >
              {saving ? <Loader2 className="motion-safe:animate-spin" /> : <Save />}
              {saving ? "保存中…" : "保存"}
            </Button>
          </div>
        </div>
        {saveError && <p className="mt-3 text-sm text-destructive" role="alert">{saveError}</p>}
      </motion.div>

      {loadingConfigs ? (
        <div className="flex items-center justify-center py-16">
          <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
        </div>
      ) : configError ? (
        <div className="space-y-3 rounded-xl border border-border/30 bg-card p-6">
          <p role="alert" className="text-sm text-destructive">配置加载失败：{configError}</p>
          <Button variant="outline" onClick={() => setConfigRetry(value => value + 1)}><RefreshCw />重试</Button>
        </div>
      ) : (
        <>
          <GeneralConfigurationForm
            hasMailPassword={hasMailPassword}
            clearMailPassword={clearMailPassword}
            setClearMailPassword={setClearMailPassword}
            configs={configs}
            setConfigs={setConfigs}
            isAdmin={isAdmin}
            saving={saving}
            localAgentLocked={localAgentLocked}
            separatePublicOrigins={separatePublicOrigins}
            setSeparatePublicOrigins={setSeparatePublicOrigins}
          />
          <VersionSettings />

        </>
      )}
    </motion.div>
  );
}
