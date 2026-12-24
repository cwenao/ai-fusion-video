export interface SystemConfigs {
  site_base_url: string;
  resource_base_url: string;
  local_agent_enabled: boolean;
  allow_register: boolean;
  mail_smtp_host: string;
  mail_smtp_port: string;
  mail_username: string;
  mail_password: string;
  mail_ssl: boolean;
  mail_from: string;
}

export interface SystemConfigItem {
  configKey: string;
  configValue: string;
  readOnly: boolean;
  hasSecret: boolean;
}

export const emptyConfigs: SystemConfigs = {
  site_base_url: "",
  resource_base_url: "",
  local_agent_enabled: false,
  allow_register: false,
  mail_smtp_host: "",
  mail_smtp_port: "",
  mail_username: "",
  mail_password: "",
  mail_ssl: false,
  mail_from: "",
};

// 只提交修改过的字段，避免另一位管理员保存其他设置时覆盖当前开关。
export function changedSettings(current: SystemConfigs, original: SystemConfigs) {
  const changes: Record<string, string> = {};
  for (const key of Object.keys(current) as (keyof SystemConfigs)[]) {
    if (key === "mail_password" && (!current[key].trim() || current[key].trim() === "****")) {
      continue;
    }
    if (current[key] !== original[key]) {
      changes[key] = String(current[key]);
    }
  }
  return changes;
}

export function normalizePublicUrl(value: string): string {
  return value.trim().replace(/\/+$/, "");
}

export function isLocalOrPrivateUrl(value: string): boolean {
  if (!value.trim()) {
    return false;
  }
  try {
    const hostname = new URL(value).hostname.toLowerCase();
    if (hostname === "localhost" || hostname === "127.0.0.1" || hostname === "::1") {
      return true;
    }
    if (/^10\./.test(hostname) || /^192\.168\./.test(hostname)) {
      return true;
    }
    const match = hostname.match(/^172\.(\d+)\./);
    return Boolean(match && Number(match[1]) >= 16 && Number(match[1]) <= 31);
  } catch {
    return false;
  }
}
