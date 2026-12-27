import { http } from "./client";
import { supervisionPhase5bApi, type Overview } from "./supervision-phase5b";

export interface Timing {
  projectedCompletionAt: string | null;
  deadlineBreach: boolean | null;
  latestStartAt: Record<string, string>;
}
export interface Progress extends Timing {
  runId: number | null;
  runEpoch: number | null;
  status: string | null;
  budget: { spentActualUnits: number; reservedUnits: number; frozenCount: number };
  latestEventCursor: string;
}
export interface Target {
  targetId: number;
  targetKind: string;
  targetVersion: number | null;
}
export interface DecisionLink extends Target {
  title: string;
  decisionId: number | null;
  decisionVersion: number | null;
  dependencyDigest: string | null;
  sessionId: number | null;
  orcaStatus: string | null;
  requestedBudgetUnits: number | null;
}
export interface Card {
  causeGroupKey: string;
  items: DecisionLink[];
}
export interface Proof {
  targetVersion: number;
  dependencyDigest: string;
  shotNumber: string;
  lockState: string;
  lockVersion: number;
}
export interface Member extends Proof {
  targetId: number;
}
export interface Group {
  groupKey: string;
  shots: Member[];
}
export interface SignResult extends Group {
  status: "REOPENED" | "SIGNED";
  conflicts: { expected: Member | null; current: Member | null; reason: string }[];
}
export interface Review {
  groups: Group[];
  sessionIds: number[];
  triage: { green: number; amber: number; red: number; greenSigned: boolean } | null;
  overrides: (Target & { allowedAction: string; expiresAt: string; status: string })[];
}
export interface Source {
  sourceKind: string;
  sourceId: number;
  runId: number;
  runEpoch: number;
}
export interface Impact extends Timing {
  source: Source;
  affectedShots: (Proof & { shotId: number; minUnits: number; maxUnits: number })[];
  spentActualUnits: number;
  estimatedIncrementalMinUnits: number;
  estimatedIncrementalMaxUnits: number;
  representativeRequired: boolean;
  scopeDigest: string;
  maxDirectBulkReshootShots: number;
}
export interface Candidate {
  candidateId: number;
  branchLabel: string;
  videoUrl: string;
  durationMs: number;
  actualUnits: number;
  quoteUpperBound: number;
  model: string;
  dialect: string;
  evidenceGrade: string;
  qualityScore: number | null;
  characterConsistencyScore: number | null;
  motionAnatomyScore: number | null;
  width: number;
  height: number;
  hasAudio: boolean;
  promptDiff: string;
}
export interface Comparison {
  sessionId: number;
  decisionId: number | null;
  representativeShotId: number;
  targetVersion: number;
  dependencyDigest: string;
  scopeDigest: string;
  status: string;
  winnerCandidateId: number | null;
  candidates: Candidate[];
}
export interface Rule {
  id: number;
  constraintText: string;
  status: string;
  version: number;
  effectiveFromEpisode: number;
  effectiveToEpisode: number;
}
export interface Replay {
  rule: Rule;
  replayDigest: string;
  potentialFalseImpactShots: { shotId: number; shotNumber: string; lockState: string; targetVersion: number; reason: string }[];
}
export interface Snapshot {
  progress: Progress;
  cards: Card[];
  review: Review | null;
  overview: Overview;
  episode?: number;
  rules: Rule[];
}

export function directorApi(id: number) {
  const base = `/api/supervision/projects/${id}`;
  const get = <T>(path: string) => http.get<never, T>(base + path);
  const post = <T>(path: string, data: object) => http.post<never, T>(base + path, data, { timeout: 180000 });
  const decide = (decisionId: number, expectedVersion: number, action: string, fields?: object) =>
    post<{ overrideToken: string | null }>(`/decisions/${decisionId}/decide`, { action, expectedVersion, ...fields });
  const requestOverride = (target: Target) =>
    post<{ id: number; version: number; evidence: { targetVersion: number } }>("/decisions", {
      decisionType: "EXCEPTION_ESCALATION", category: "LOCKED_OVERRIDE",
      title: "画框微创 · 单次覆写", targetKind: target.targetKind, targetId: target.targetId,
      evidence: { allowedAction: "CANVAS_REDLINE", revision: target.targetVersion },
    });
  return {
    requestOverride,
    async snapshot(selected?: number, runId?: number, locate?: URLSearchParams): Promise<Snapshot> {
      const [progress, cards, overview, rules] = await Promise.all([
        get<Progress>("/director/progress" + (runId ? `?runId=${runId}` : "")),
        get<Card[]>("/director/decisions"),
        supervisionPhase5bApi.overview(id, selected),
        get<Rule[]>("/critique-rules"),
      ]);
      const episode = selected ?? overview.episodes[0]?.id;
      const read = (value: number) => get<Review>(`/director/review?episodeId=${value}`);
      const review = episode ? await read(episode) : null;
      const atEpisode = async (next: number | undefined, detail: Review | null) => ({
        progress, cards, rules, episode: next, review: detail,
        overview: next === selected ? overview : await supervisionPhase5bApi.overview(id, next),
      });
      if (selected || !episode || !locate || overview.episodes.length === 1 || locate.has("sessionId")) {
        return atEpisode(episode, review);
      }
      const group = locate.get("group");
      const target = locate.get("targetId");
      const looking = group || target;
      if (!looking && (cards.length || locate.has("task"))) {
        return atEpisode(episode, review);
      }
      // 有明确目标时只接受所在集。自动进入时找首个有待办的分集。
      for (const entry of overview.episodes) {
        const candidate = entry.id === episode ? review! : await read(entry.id);
        const colors = candidate.triage;
        if (!looking && (candidate.groups.length || colors?.amber || colors?.red || (colors?.green && !colors.greenSigned))) {
          return atEpisode(entry.id, candidate);
        }
        if (looking && candidate.groups.some(g => (!group || g.groupKey === group)
          && (!target || g.shots.some(shot => String(shot.targetId) === target)))) {
          return atEpisode(entry.id, candidate);
        }
        if (target && colors?.red) {
          const triage = await supervisionPhase5bApi.overview(id, entry.id);
          if (Object.values(triage.redlineProtection!.targetsByShot).flat().some(t =>
            t.targetKind === locate.get("targetKind") && String(t.targetId) === target)) {
            return { progress, cards, rules, episode: entry.id, review: candidate, overview: triage };
          }
        }
      }
      return atEpisode(episode, review);
    },
    decide,
    async issue(target: Target, existing?: DecisionLink) {
      let pending;
      if (existing) {
        pending = { id: existing.decisionId!, version: existing.decisionVersion! };
      } else {
        pending = await requestOverride(target);
        if (pending.evidence.targetVersion !== target.targetVersion) {
          throw new Error("锁稿版本已变化，请刷新后重新核对");
        }
      }
      const grant = await decide(pending.id, pending.version, "GRANT_OVERRIDE", {
        grantMode: "SINGLE_USE", overrideTtlMinutes: 5, allowedAction: "CANVAS_REDLINE",
      });
      if (!grant.overrideToken) {
        throw new Error("未取得覆写令，请刷新目标后重试");
      }
      return grant.overrideToken;
    },
    sign: (groups: Group[]) => post<SignResult[]>("/signoff/groups", { groups, lockApproved: true }),
    impact: (source: Source) => post<Impact>("/lineage/impact", source),
    trial: (data: object) => post<Comparison>("/tournaments/representative", data),
    compare: (session: number) => get<Comparison>(`/tournaments/${session}/compare`),
    approve: ({ sessionId, targetVersion, dependencyDigest, scopeDigest }: Comparison) =>
      post<Impact>("/lineage/approve-representative", {
        representativeApproved: true, sessionId, targetVersion, dependencyDigest, scopeDigest,
      }),
    draft: (data: object) => post<Replay>("/critique-rules", data),
    replay: (ruleId: number) => get<Replay>(`/critique-rules/${ruleId}`),
    change: (rule: Rule, action: "activate" | "revoke", replayDigest?: string) =>
      post<Replay>(`/critique-rules/${rule.id}/${action}`, { version: rule.version, replayDigest }),
  };
}
