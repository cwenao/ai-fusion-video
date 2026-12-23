"use client";

import { useRef, useState, type FormEvent } from "react";
import { Film, Plus, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { resolveMediaUrl } from "@/lib/api/client";
import { accessMedia } from "@/lib/api/media";
import {
  supervisionPhase5aApi as api, type ActionSequenceStrip, type Motion, type TimeRemap,
} from "@/lib/api/supervision-phase5a";
import { phaseLabels, validTiming, validateChain } from "@/lib/supervision-phase5a-helpers";
import { Choice, Field, formValues, usePhase5a } from "./Phase5aControls";
import { ReviewAndGatewayForms } from "./ReviewAndGatewayForms";

const bridges = { NONE: "直接切镜", IMPACT_CLASH_REVERSAL: "碰撞反转", WHIP_PAN_BRIDGE: "甩镜" };
const defaultPhases: Motion["phase"][] = ["WIND_UP", "DASH", "CLASH", "RECOIL", "POSE"];

interface MotionRow {
  key: number;
  shot?: Motion;
}

function ShotRow({ i, row, remove, changed }: {
  i: number;
  row: MotionRow;
  remove?: () => void;
  changed: () => void;
}) {
  const shot = row.shot;
  return (
    <fieldset className="grid min-w-0 gap-3 rounded-lg border border-border/20 bg-background/70 p-3 sm:grid-cols-3">
      <Field label={`第 ${i + 1} 镜编号`} name={i + "-id"} type="number" min={1} defaultValue={shot?.shotId} />
      <Choice name={i + "-phase"} label="阶段" onChange={changed} options={phaseLabels} initial={shot?.phase ?? defaultPhases[Math.min(i, 4)]} />
      <Choice name={i + "-bridge"} label="切镜方式" onChange={changed} options={bridges} initial={shot?.cutBridgeType ?? "NONE"} />
      <Field label="入镜角度" name={i + "-entry"} type="number" min={0} max={360} step="any"
        defaultValue={shot?.entryVectorDeg ?? 0} />
      <Field label="出镜角度" name={i + "-exit"} type="number" min={0} max={360} step="any"
        defaultValue={shot?.exitVectorDeg ?? 0} />
      <Field label="动量" name={i + "-momentum"} type="number" min={0} max={100} step="any"
        defaultValue={shot?.momentumLevel ?? 50} />
      <div className="flex min-w-0 items-end gap-2 sm:col-span-3">
        <div className="min-w-0 flex-1">
          <Field label="动作姿态" name={i + "-pose"} maxLength={500} defaultValue={shot?.pose} placeholder="如，沉肩屈膝，重心前移" />
        </div>
        {remove && (
          <Button variant="destructive-ghost" type="button" size="icon" aria-label="移除镜头" onClick={remove}>
            <Trash2 />
          </Button>
        )}
      </div>
    </fieldset>
  );
}

export function KinematicHitStopGatewayPanel({ projectId }: { projectId: number }) {
  const state = usePhase5a(projectId);
  const { data, busy, run, reload } = state;
  const [result, setResult] = useState<ActionSequenceStrip>();
  const [dirty, setDirty] = useState(true);
  const [preview, setPreview] = useState<string>();
  const [revision, setRevision] = useState(0);
  const [rows, setRows] = useState<MotionRow[]>([{ key: 0 }, { key: 1 }, { key: 2 }]);
  const serial = useRef(3);
  const timing: TimeRemap | undefined = result && JSON.parse(result.timeRemapSpecJson);
  const passed = !dirty && result?.momentumGateStatus === "PASSED";

  function choose(item?: ActionSequenceStrip) {
    const shots: (Motion | undefined)[] = item ? JSON.parse(item.beatPhasesJson) : [undefined, undefined, undefined];
    setRows(shots.map((shot) => ({ key: serial.current++, shot })));
    setRevision((current) => current + 1);
    setResult(item);
    setDirty(!item);
    setPreview(undefined);
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { value, number } = formValues(event.currentTarget);
    void run(async () => {
      const shots = rows.map((_, i): Motion => ({
        shotId: number(i + "-id"),
        phase: value(i + "-phase") as Motion["phase"],
        entryVectorDeg: number(i + "-entry"),
        exitVectorDeg: number(i + "-exit"),
        momentumLevel: number(i + "-momentum"),
        cutBridgeType: value(i + "-bridge") as Motion["cutBridgeType"],
        pose: value(i + "-pose"),
      }));
      validateChain(shots);
      const timeRemapSpec: TimeRemap = {
        slowMoFactor: number("slow"), fastStepFactor: number("fast"),
        animeStepCadence: value("cadence") as TimeRemap["animeStepCadence"],
        hitStopFreezeMs: number("freeze"),
      };
      if (!validTiming(timeRemapSpec)) {
        throw new Error("请核对变速与顿帧参数");
      }
      choose(await api.upsertAndGate(projectId, {
        episodeId: number("episode"), sequenceCode: value("code"), title: value("title"), shots, timeRemapSpec,
      }));
    });
  }

  async function view(mediaId: string) {
    const access = await accessMedia(mediaId);
    const url = resolveMediaUrl(access.url);
    if (!url) {
      throw new Error("视频暂不可用，请刷新后重试");
    }
    setPreview(url);
  }

  return (
    <section className="flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card p-4">
      <header className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="font-semibold">跨镜动作合成</h2>
        {reload}
      </header>
      <div className="flex flex-wrap gap-2">
        <Button variant="outline" disabled={busy} onClick={() => choose()}>新建</Button>
        {data?.sequences.map((item) => (
          <Button key={item.id} variant="secondary" aria-pressed={result?.id === item.id}
            disabled={busy} onClick={() => choose(item)}>{item.title}</Button>
        ))}
      </div>
      <form key={revision} onSubmit={submit} onChange={() => setDirty(true)}>
        <fieldset disabled={busy} className="grid min-w-0 items-start gap-4 p-1 lg:grid-cols-[minmax(0,2fr)_minmax(16rem,1fr)]">
          <div className="flex min-w-0 flex-col gap-3">
            <div className="grid min-w-0 gap-3 sm:grid-cols-3">
              <Field label="分镜分集编号" name="episode" type="number" min={1} defaultValue={result?.episodeId} readOnly={!!result} />
              <Field label="序列编码" name="code" maxLength={64} defaultValue={result?.sequenceCode} readOnly={!!result} />
              <Field label="动作名称" name="title" maxLength={128} defaultValue={result?.title} />
            </div>
            {rows.map((row, i) => (
              <ShotRow key={row.key} i={i} row={row} changed={() => setDirty(true)} remove={rows.length > 3 ? () => {
                setRows(rows.filter((item) => item.key !== row.key));
                setDirty(true);
              } : undefined} />
            ))}
            <Button type="button" variant="outline" disabled={rows.length >= 10} onClick={() => {
              setRows([...rows, { key: serial.current++ }]);
              setDirty(true);
            }}><Plus />添加连续镜头</Button>
          </div>
          <aside className="flex min-w-0 flex-col gap-3 text-sm">
            <h3 className="font-medium">变速与打击顿帧</h3>
            <Field label="蓄力倍率" name="slow" type="number" min={0.45} max={0.6} step="any"
              defaultValue={timing?.slowMoFactor ?? 0.5} />
            <Field label="疾冲倍率" name="fast" type="number" min={1.8} max={2.4} step="any"
              defaultValue={timing?.fastStepFactor ?? 2} />
            <Choice name="cadence" label="疾冲节奏" onChange={() => setDirty(true)} initial={timing?.animeStepCadence ?? "TWOS"}
              options={{ TWOS: "二拍一", THREES: "三拍一" }} />
            <Field label="打击停顿（毫秒）" name="freeze" type="number" min={80} max={160}
              defaultValue={timing?.hitStopFreezeMs ?? 120} />
            {result && !dirty && (
              <>
                <strong>{passed ? "动势校验通过" : "请调整动势"}</strong>
                {(JSON.parse(result.violationDetailsJson) as {
                  fromShotId: number; toShotId: number; reason: string; suggestion: string;
                }[]).map((v) => (
                  <p key={v.fromShotId + v.reason} className="text-destructive">
                    #{v.fromShotId} → #{v.toShotId} · {v.reason}，{v.suggestion}
                  </p>
                ))}
              </>
            )}
            {passed && timing ? (
              <Button type="button" onClick={() => run(async () => {
                const output = await api.renderActionHitStop(projectId, {
                  sequenceCode: result.sequenceCode, timeRemapSpec: timing,
                });
                choose(output);
                if (output.renderedSequenceMediaId) {
                  await view(output.renderedSequenceMediaId);
                }
              })}><Film />{busy ? "处理中…" : "合成视频"}</Button>
            ) : <Button type="submit">保存并校验动势</Button>}
            {!dirty && result?.renderedSequenceMediaId && !preview && (
              <Button type="button" variant="outline" onClick={() => run(() => view(result.renderedSequenceMediaId!))}>
                查看合成视频
              </Button>
            )}
            {!dirty && preview && <video controls src={preview} className="w-full rounded-lg" />}
          </aside>
        </fieldset>
      </form>
      <ReviewAndGatewayForms projectId={projectId} state={state} />
    </section>
  );
}
