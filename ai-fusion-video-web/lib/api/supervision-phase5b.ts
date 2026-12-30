import { http, getApiBaseUrl } from "./client";
import { readAuthSession } from "./refresh-session";
import type { Target } from "./supervision-director";

export type Box = [number, number, number, number];
export type Defect = "IDENTITY_BLEED" | "EXTRA_DIGITS_LIMB" | "TRAILING_LIP_FLAP" | "MOMENTUM_REVERSE" | "SAFE_ZONE_OCCLUSION";
export type Decision = "SIGN_OFF_GREEN" | "ADOPT_ZERO_COST_PREVIEW" | "AUTHORIZE_PAID_L15" | "DISMISS";
export type Category = "CHARACTER_ANCHOR_MATRIX" | "SCENE_ACOUSTIC_RIG" | "ACTION_MANGA_PRESET" | "PROVEN_SHOT_RECIPE";

export interface ReviewShot {
  shotId: number;
  mediaId: string;
  version: number;
  evidence: string;
  videoUrlDigest: string | null;
  generatedVideoUrlDigest: string | null;
  dependencyDigest: string | null;
  durationMs: number;
  color: "GREEN" | "AMBER" | "RED";
  reasons: string[];
  hero: boolean;
}

export interface RedPreview {
  id: number;
  shotId: number;
  projectId: number;
  episodeId: number;
  defectCategory: string;
  defectWindowStartMs: number;
  defectWindowEndMs: number;
  zeroCostStrategy: "L1_TAIL_TRIM" | "MANGA_IMPACT_FLASH_MASK" | "MANGA_PANEL_SPLIT_MASK";
  previewMediaId: string;
  paidCreditCost: number;
  humanDecision: Exclude<Decision, "SIGN_OFF_GREEN"> | "PENDING";
  linkedAnnotationId: number | null;
  compiledL15PlanId: number | null;
  compiledMangaFxId: number | null;
  decidedBy: number | null;
  decidedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface Triage {
  revision: string;
  episodeId: number;
  shots: ReviewShot[];
  greenContactStripMediaId: string | null;
  greenBatchSignedOff: boolean;
  amberHighlightReelMediaId: string | null;
  amberReelDurationMs: number | null;
  previews: RedPreview[];
}

export interface VaultItem {
  ownerType: 1 | 2;
  ownerId: number;
  id: number;
  sourceProjectId: number;
  vaultCode: string;
  assetCategory: Category;
  title: string;
  genreTags: string[];
  provenRetentionScore: number | null;
  forkCount: number;
}

interface Lineage {
  id: number;
  vaultItemId: number | null;
  sourceProjectId: number;
  sourceEpisodeId: number | null;
  targetEntryEpisodeId: number | null;
  lineageKind: "VAULT_ASSET_FORK" | "SEASON_CANON_HANDOVER";
  inheritedManifestJson: string;
  ownerType: 1 | 2;
  ownerUserId: number;
  targetProjectId: number;
  executedBy: number;
  createdAt: string;
  updatedAt: string;
}

export interface Overview {
  episodes: { id: number; number: number; title: string }[];
  triage: Triage | null;
  vault: VaultItem[];
  lineage: Lineage[];
  canManage: boolean;
  canEdit: boolean;
  vaultAvailable: boolean;
  redlineProtection: {
    episodeLocked: boolean;
    lockedShotIds: number[];
    targetsByShot: Record<number, Target[]>;
  } | null;
}

const base = (projectId: number) => `/api/projects/${projectId}/supervision/phase5b`;
const mediaJob = { timeout: 600000 };

export const supervisionPhase5bApi = {
  overview(projectId: number, episodeId?: number, signal?: AbortSignal) {
    return http.get<never, Overview>(`${base(projectId)}/overview`, { params: { episodeId }, signal });
  },
  build(projectId: number, episodeId: number) {
    return http.post<never, Triage>(`${base(projectId)}/attention-triage/build`, { episodeId }, mediaJob);
  },
  decide(projectId: number, body: { episodeId: number; revision: string; decision: Decision; previewId?: number }) {
    return http.post<never, Triage>(`${base(projectId)}/attention-triage/decide`, { ...body, humanAction: true });
  },
  async compile(projectId: number, body: {
    episodeId: number; previewId: number; frameTimeMs: number; box: Box; defect: Defect;
  }, token?: string) {
    const path = `${base(projectId)}/canvas-redline/to-prescription`;
    if (!token) {
      return http.post<never, RedPreview>(path, body);
    }
    // 单次写禁止自动重放和跨站重定向，错误对象不携带请求配置。
    const session = readAuthSession();
    if (!session) {
      throw new Error("请重新登录后签发覆写令");
    }
    const response = await fetch(getApiBaseUrl() + path, {
      method: "POST", redirect: "error", cache: "no-store",
      headers: {
        Authorization: "Bearer " + session.accessToken,
        "Content-Type": "application/json",
        "X-Fusion-Override-Grant-Id": token,
      },
      body: JSON.stringify(body),
    });
    if (!response.ok) {
      throw new Error("画框提交失败，请核对锁稿版本和画框时间后重新签发");
    }
    const result = await response.json();
    if (result.code !== 0) {
      throw new Error("画框未生效，请刷新目标后重试");
    }
    return result.data as RedPreview;
  },
  promote(projectId: number, body: {
    assetCategory: Category; sourceAssetId: number; vaultCode: string; title: string; genreTags: string[];
  }) {
    return http.post<never, VaultItem>(`${base(projectId)}/studio-ip-vault/promote`, body);
  },
  fork(projectId: number, body: { vaultItemId: number; targetId: number; voiceShotId?: number; targetShotIds?: number[] }) {
    return http.post<never, Lineage>(`${base(projectId)}/studio-ip-vault/fork`, body, mediaJob);
  },
  handover(projectId: number, body: {
    sourceProjectId: number; sourceFinalEpisodeId: number; targetEntryEpisodeId: number; targetBindings?: Record<string, string>;
  }) {
    return http.post<never, Lineage>(`${base(projectId)}/season-canon/handover`, body, mediaJob);
  },
};
