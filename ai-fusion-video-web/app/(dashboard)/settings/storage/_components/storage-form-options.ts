import { getStorageProviderOption, renderEndpointTemplate, VOLCENGINE_TOS, type StorageConfig as StorageConfigType } from "@/lib/api/storage";

export function getProviderOption(provider?: string) {
  return getStorageProviderOption(provider || "generic_s3");
}

export function getProviderDefaultOptions(provider?: string) {
  if (provider === VOLCENGINE_TOS) {
    return {};
  }
  const option = getProviderOption(provider);
  return {
    pathStyleAccessEnabled: option.pathStyleAccessEnabled,
    chunkedEncodingEnabled: option.chunkedEncodingEnabled,
    checksumCalculation: "WHEN_REQUIRED" as const,
  };
}

export function buildEndpoint(provider?: string, region?: string) {
  return renderEndpointTemplate(provider || "generic_s3", region);
}

export function hasEndpointTemplate(provider?: string) {
  return !!getProviderOption(provider).endpointTemplate;
}

export function isTemplateEndpoint(provider?: string, region?: string, endpoint?: string) {
  const generated = buildEndpoint(provider, region);
  return !!generated && generated === endpoint;
}

export function endpointPlaceholder(provider?: string) {
  const option = getProviderOption(provider);
  return option.endpointTemplate || "https://s3.example.com";
}

export function normalizeStorageType(config: Pick<StorageConfigType, "type" | "provider" | "endpoint" | "bucketName">) {
  const type = config.type.trim().toLowerCase();
  if (type === "local") {
    return "local";
  }
  if (type === "s3" || type === "aliyun_oss" || type === "tencent_cos") {
    return "s3";
  }
  if (config.provider || config.endpoint || config.bucketName) {
    return "s3";
  }
  return "local";
}

export function normalizeStorageProvider(config: Pick<StorageConfigType, "type" | "provider">) {
  if (config.provider) {
    return config.provider.trim().toLowerCase();
  }
  const type = config.type.trim().toLowerCase();
  if (type === "aliyun_oss" || type === "tencent_cos") {
    return type;
  }
  return "generic_s3";
}
