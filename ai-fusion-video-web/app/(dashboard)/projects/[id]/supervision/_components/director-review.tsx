"use client";

import { useState } from "react";
import { selectedItem } from "@/lib/supervision-director";
import type { PanelProps } from "./director-panels";
import { StudioPicker } from "./phase5b-controls";
import { GroupedSignOff } from "./grouped-sign-off";
import { AttentionTriageCanvasRedlinePanel } from "./AttentionTriageCanvasRedlinePanel";
import { CritiqueRules } from "./rule-replay";
import { ScreeningDrawer } from "./screening-drawer";
import { ImpactTrial } from "./impact-trial";

export function ReviewPanel(props: PanelProps) {
  const { projectId, data, query, navigate, reload } = props;
  const [annotation, setAnnotation] = useState<number | undefined>(Number(query.get("annotation")) || undefined);
  const item = selectedItem(data.cards, query);
  const redline = selectedItem(data.cards.filter(card => card.causeGroupKey.startsWith("LOCKED_OVERRIDE:")), query);
  const trialFirst = !!item?.sessionId || query.has("sessionId");
  const linkedShot = !trialFirst && !query.has("group") && query.get("targetKind") === "shot"
    ? data.overview.triage?.shots.find(shot => String(shot.shotId) === query.get("targetId")
      && (!query.has("targetVersion") || String(shot.version) === query.get("targetVersion"))) : undefined;
  return (
    <div className="flex min-w-0 flex-col gap-4">
      {data.episode && <div className="flex flex-wrap items-center gap-3">
        <StudioPicker label="验收分集" value={data.episode}
          items={data.overview.episodes.map(e => ({ value: e.id, label: `第 ${e.number} 集 · ${e.title}` }))}
          onChange={value => navigate("review", { episodeId: String(value) })} />
        {data.review?.triage && <p className="text-sm text-muted-foreground">
          绿灯 {data.review.triage.green} · 黄灯 {data.review.triage.amber} · 红灯 {data.review.triage.red}
        </p>}
      </div>}
      {data.episode && <ScreeningDrawer key={data.episode} episode={data.episode} project={projectId} />}
      {trialFirst && <ImpactTrial {...props} />}
      {data.episode && <GroupedSignOff {...props} />}
      <AttentionTriageCanvasRedlinePanel key={`${data.episode}-${data.review?.triage?.greenSigned}`}
        projectId={projectId} overview={data.overview} episodeId={data.episode} target={redline} linkedShot={linkedShot?.shotId} onDecision={reload} onDraft={setAnnotation} />
      {!trialFirst && <ImpactTrial {...props} />}
      <CritiqueRules key={annotation} {...props} annotation={annotation} />
    </div>
  );
}
