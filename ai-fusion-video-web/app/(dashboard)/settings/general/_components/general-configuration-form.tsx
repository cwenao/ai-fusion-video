"use client";

import type { Dispatch, SetStateAction } from "react";
import { StoredCredential } from "../../stored-credential";
import { Globe, Mail } from "lucide-react";
import { motion } from "framer-motion";
import { Switch } from "@/components/ui/switch";
import { Input } from "@/components/ui/input";
import { itemVariants, settingsTypography } from "../../_shared";
import { isLocalOrPrivateUrl, type SystemConfigs } from "./general-settings-types";

interface GeneralConfigurationFormProps {
  configs: SystemConfigs;
  hasMailPassword: boolean;
  clearMailPassword: boolean;
  setClearMailPassword: (value: boolean) => void;
  setConfigs: Dispatch<SetStateAction<SystemConfigs>>;
  isAdmin: boolean;
  saving: boolean;
  localAgentLocked: boolean;
  separatePublicOrigins: boolean;
  setSeparatePublicOrigins: Dispatch<SetStateAction<boolean>>;
}

export function GeneralConfigurationForm({
  hasMailPassword, clearMailPassword, setClearMailPassword,
  configs, setConfigs, isAdmin, saving, localAgentLocked, separatePublicOrigins, setSeparatePublicOrigins,
}: GeneralConfigurationFormProps) {
  return (<>
          <motion.div
            variants={itemVariants}
            className="rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm p-6"
          >
            <div className="flex flex-col items-start gap-4 sm:flex-row sm:justify-between">
              <div>
                <div className="flex items-center gap-2">
                  <Globe className="h-4 w-4 text-primary" />
                  <h3 className={settingsTypography.sectionTitle}>公网访问地址</h3>
                </div>
                <p className="mt-2 text-xs text-muted-foreground leading-relaxed">
                  已根据当前访问入口预填。云端模型读取资源时，需要可公网访问的资源地址。
                </p>
              </div>
              <div className="flex shrink-0 items-center gap-2">
                <label htmlFor="separate_origins" className="text-xs text-muted-foreground">前后端不同域名</label>
                <Switch
                  id="separate_origins"
                  disabled={!isAdmin || saving}
                  checked={separatePublicOrigins}
                  onCheckedChange={(checked) => {
                    setSeparatePublicOrigins(checked);
                    if (!checked) {
                      setConfigs((previous) => ({ ...previous, resource_base_url: previous.site_base_url }));
                    }
                  }}
                />
              </div>
            </div>

            {separatePublicOrigins ? (
              <div className="mt-4 grid gap-4 md:grid-cols-2">
                <div className="flex min-w-0 flex-col gap-2">
                  <label htmlFor="site_base_url" className="block text-xs font-medium">前端站点地址</label>
                  <Input id="site_base_url"
                    type="url"
                    disabled={!isAdmin || saving}
                    value={configs.site_base_url}
                    onChange={(e) =>
                      setConfigs((prev) => ({ ...prev, site_base_url: e.target.value }))
                    }
                    placeholder="https://app.example.com"
                    className="h-11 px-4"
                  />
                </div>
                <div className="flex min-w-0 flex-col gap-2">
                  <label htmlFor="resource_base_url" className="block text-xs font-medium">后端资源地址</label>
                  <Input id="resource_base_url"
                    type="url"
                    disabled={!isAdmin || saving}
                    value={configs.resource_base_url}
                    onChange={(e) =>
                      setConfigs((prev) => ({ ...prev, resource_base_url: e.target.value }))
                    }
                    placeholder="https://api.example.com"
                    className="h-11 px-4"
                  />
                </div>
              </div>
            ) : (
              <div className="mt-4">
                <Input
                  type="url"
                  aria-label="公网访问地址"
                  disabled={!isAdmin || saving}
                  value={configs.site_base_url}
                  onChange={(e) =>
                    setConfigs((prev) => ({
                      ...prev,
                      site_base_url: e.target.value,
                      resource_base_url: e.target.value,
                    }))
                  }
                  placeholder="https://fusion.example.com"
                  className="h-11 px-4"
                />
              </div>
            )}

            {isLocalOrPrivateUrl(configs.resource_base_url) ? (
              <p className="mt-3 text-xs text-amber-600">
                当前是本地或内网地址，云端 AI 无法直接读取本地资源；需要 URL 传图时请使用对象存储或公网隧道。
              </p>
            ) : null}
          </motion.div>

          <motion.div
            variants={itemVariants}
            className="mt-6 rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm p-6"
          >
            <div id="local-agent" className="flex scroll-my-4 items-start justify-between gap-4">
              <div className="flex min-w-0 flex-col gap-2">
                <label htmlFor="local_agent_enabled" className={settingsTypography.sectionTitle}>
                  本地 Agent 发现
                </label>
                <p id="local_agent_description" className={settingsTypography.metadata}>
                  {localAgentLocked
                    ? "当前部署已禁用本地 Agent，请联系部署管理员解除限制。"
                    : "开启后可在「AI 配置」中发现并登录后端的 Codex，所有用户共用账号额度。关闭后暂停调用，保留登录状态和模型配置。"}
                </p>
              </div>
              <Switch
                id="local_agent_enabled"
                aria-describedby="local_agent_description"
                disabled={!isAdmin || saving || localAgentLocked}
                checked={configs.local_agent_enabled}
                onCheckedChange={(checked) => setConfigs((prev) => ({ ...prev, local_agent_enabled: checked }))}
              />
            </div>

            <div className="mt-5 flex items-start justify-between gap-4 border-t border-border/20 pt-5">
              <div className="flex min-w-0 flex-col gap-2">
                <label htmlFor="allow_register" className={settingsTypography.sectionTitle}>公开注册</label>
                <p id="registration_description" className={settingsTypography.metadata}>
                  仅在系统完成管理员初始化后生效。开启后，访客可以通过用户名和密码注册账号。
                </p>
              </div>
              <Switch
                id="allow_register"
                aria-describedby="registration_description"
                disabled={!isAdmin || saving}
                checked={configs.allow_register}
                onCheckedChange={(checked) => setConfigs((prev) => ({ ...prev, allow_register: checked }))}
              />
            </div>
          </motion.div>

          <motion.div
            variants={itemVariants}
            className="mt-6 rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm p-6"
          >
            <div className="flex items-center gap-2 mb-4">
              <Mail className="h-4 w-4 text-primary" />
              <h3 className={settingsTypography.sectionTitle}>邮箱 SMTP 配置</h3>
            </div>

            <p className="text-xs text-muted-foreground mb-4 leading-relaxed">
              配置系统邮件发送服务，用于发送系统通知、验证码等邮件。
            </p>

            <div className="grid gap-4 md:grid-cols-2">
              <div className="flex min-w-0 flex-col gap-2">
                <label htmlFor="mail_smtp_host" className="block text-xs text-muted-foreground font-medium">SMTP 服务器地址</label>
                <Input id="mail_smtp_host"
                  type="text"
                  disabled={!isAdmin || saving}
                  value={configs.mail_smtp_host}
                  onChange={(e) =>
                    setConfigs((prev) => ({ ...prev, mail_smtp_host: e.target.value }))
                  }
                  placeholder="smtp.qq.com"
                  className="h-11 px-4"
                />
              </div>

              <div className="flex min-w-0 flex-col gap-2">
                <label htmlFor="mail_smtp_port" className="block text-xs text-muted-foreground font-medium">SMTP 端口</label>
                <Input id="mail_smtp_port"
                  type="text"
                  disabled={!isAdmin || saving}
                  value={configs.mail_smtp_port}
                  onChange={(e) =>
                    setConfigs((prev) => ({ ...prev, mail_smtp_port: e.target.value }))
                  }
                  placeholder="465"
                  className="h-11 px-4"
                />
              </div>

              <div className="flex min-w-0 flex-col gap-2">
                <label htmlFor="mail_username" className="block text-xs text-muted-foreground font-medium">发件人邮箱账户</label>
                <Input id="mail_username"
                  type="email"
                  disabled={!isAdmin || saving}
                  value={configs.mail_username}
                  onChange={(e) =>
                    setConfigs((prev) => ({ ...prev, mail_username: e.target.value }))
                  }
                  placeholder="your-email@qq.com"
                  className="h-11 px-4"
                />
              </div>

              <div className="flex min-w-0 flex-col gap-2">
                <label htmlFor="mail_password" className="block text-xs text-muted-foreground font-medium">发件箱密码/授权码</label>
                <Input id="mail_password"
                  type="password"
                  autoComplete="new-password"
                  disabled={!isAdmin || saving || clearMailPassword}
                  value={configs.mail_password}
                  onChange={(e) =>
                    setConfigs((prev) => ({ ...prev, mail_password: e.target.value }))
                  }
                  placeholder="输入新密码或授权码"
                  className="h-11 px-4"
                />
                <StoredCredential
                  configured={hasMailPassword}
                  clear={clearMailPassword}
                  onClear={setClearMailPassword}
                  disabled={!isAdmin || saving}
                />
              </div>

              <div className="flex min-w-0 flex-col gap-2">
                <label htmlFor="mail_from" className="block text-xs text-muted-foreground font-medium">自定义发件人名称</label>
                <Input id="mail_from"
                  type="text"
                  disabled={!isAdmin || saving}
                  value={configs.mail_from}
                  onChange={(e) =>
                    setConfigs((prev) => ({ ...prev, mail_from: e.target.value }))
                  }
                  placeholder="融光视频平台 &lt;your-email@qq.com&gt;"
                  className="h-11 px-4"
                />
              </div>

              <div className="flex items-center justify-between mt-6 md:mt-8">
                <div className="space-y-0.5">
                  <label htmlFor="mail_ssl" className="block text-xs text-muted-foreground font-medium">启用 SSL/TLS</label>
                  <p className="text-[10px] text-muted-foreground/75 leading-none">常用 SSL 端口如 465 需要开启此项</p>
                </div>
                <Switch
                  id="mail_ssl"
                  disabled={!isAdmin || saving}
                  checked={configs.mail_ssl}
                  onCheckedChange={(checked) => setConfigs((prev) => ({ ...prev, mail_ssl: checked }))}
                />
              </div>
            </div>
          </motion.div>

  </>);
}
