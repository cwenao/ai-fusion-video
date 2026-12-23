"use client";

import { useRef, useState, type FormEvent } from "react";
import { LockKeyhole, Plus, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Textarea } from "@/components/ui/textarea";
import {
  supervisionPhase5aApi as api, type Block, type ScriptResult,
} from "@/lib/api/supervision-phase5a";
import { blockLabels, declarations, scriptLabels } from "@/lib/supervision-phase5a-helpers";
import { ReviewAndGatewayForms } from "./ReviewAndGatewayForms";
import { Choice, Field, formValues, usePhase5a } from "./Phase5aControls";

function ScriptBlock({ index, block, remove, changed }: {
  index: number;
  block?: Block;
  remove?: () => void;
  changed: () => void;
}) {
  const [kind, setKind] = useState<Block["blockType"]>(block?.blockType ?? "VISUAL_ACTION");
  const names = (type: string) =>
    block?.newAssetDeclarations?.filter((item) => item.type === type).map((item) => item.name).join("、");
  return (
    <fieldset className="flex min-w-0 flex-col gap-3 rounded-lg border border-border/20 bg-background/70 p-3">
      <div className="flex items-center justify-between gap-2">
        <span className="text-sm font-medium">第 {index + 1} 块</span>
        {remove && (
          <Button variant="destructive-ghost" type="button" size="icon" aria-label="删除剧本块" onClick={remove}>
            <Trash2 />
          </Button>
        )}
      </div>
      <div className="grid min-w-0 gap-3 sm:grid-cols-3">
        <Field label="场次" name={index + "-scene"} defaultValue={block?.sceneCode} placeholder="如 1-1" maxLength={64} />
        <Choice<Block["blockType"]> name={index + "-kind"} label="类型" options={blockLabels} initial={kind} onChange={(next) => {
          setKind(next);
          changed();
        }} />
        <Field label="时长（毫秒）" name={index + "-ms"} type="number" min={10} max={600000}
          defaultValue={block?.estimatedDurationMs ?? 2000} />
      </div>
      <label className="flex min-w-0 flex-col gap-2 text-sm">
        可见动作
        <Textarea name={index + "-visual"} defaultValue={block?.visualActionText ?? ""}
          required={kind === "VISUAL_ACTION" || kind === "CLIFFHANGER_HOOK"}
          placeholder="如，林舟挑开帘子，剑尖停在门前" maxLength={8000} className="user-invalid:border-destructive" />
      </label>
      {kind === "DIALOGUE" && (
        <Field label="发言角色资产编号" name={index + "-speaker"} type="number" min={1}
          defaultValue={block?.speakerCharacterId ?? ""} />
      )}
      {kind !== "VISUAL_ACTION" && (
        <Field label="台词" name={index + "-line"} defaultValue={block?.dialogueText ?? ""}
          required={kind !== "CLIFFHANGER_HOOK"} maxLength={8000} />
      )}
      {kind === "CLIFFHANGER_HOOK" && (
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="悬念编码" name={index + "-hook"} defaultValue={block?.cliffhangerRefCode ?? ""} />
          <Field label="兑现集号" name={index + "-payoff"} type="number" min={1}
            defaultValue={block?.cliffhangerPayoffEpisodeNo ?? ""} />
        </div>
      )}
      <details>
        <summary className="cursor-pointer text-sm text-muted-foreground">场景绑定与新增资产</summary>
        <div className="grid gap-3 p-1 pt-3 sm:grid-cols-2">
          <Field label="场景绑定编号" type="number" min={1} name={index + "-rig"} required={false}
            defaultValue={block?.referencedSceneRigId ?? ""} />
          {(["character", "scene", "prop"] as const).map((type, i) => (
            <Field key={type} label={["新角色", "新场景", "新道具"][i]} required={false}
              defaultValue={names(type)} name={index + "-" + (type === "scene" ? "sceneAsset" : type)} placeholder="多个名称用顿号分隔" />
          ))}
        </div>
      </details>
    </fieldset>
  );
}

export function ScriptIrPhysicalGatePanel({ projectId }: { projectId: number }) {
  const state = usePhase5a(projectId);
  const { data, busy, run, reload } = state;
  const [result, setResult] = useState<ScriptResult>();
  const [generation, setGeneration] = useState(0);
  const [changed, setChanged] = useState(true);
  const [rows, setRows] = useState<{ id: number; block?: Block }[]>([{ id: 0 }]);
  const serial = useRef(1);
  const script = result?.script;
  const locked = script?.gateStatus === "LOCKED";

  function load(draft?: ScriptResult) {
    setGeneration((revision) => revision + 1);
    setResult(draft);
    setRows(draft ? draft.blocks.map((block) => ({ block, id: serial.current++ })) : [{ id: serial.current++ }]);
    setChanged(!draft);
  }

  function compile(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { value, number, optional } = formValues(event.currentTarget);
    void run(async () => {
      const blocks = rows.map((_, i): Block => ({
        sceneCode: value(i + "-scene"),
        blockType: value(i + "-kind") as Block["blockType"],
        speakerCharacterId: optional(i + "-speaker"),
        referencedSceneRigId: optional(i + "-rig"),
        newAssetDeclarations: declarations({
          character: value(i + "-character"), scene: value(i + "-sceneAsset"), prop: value(i + "-prop"),
        }),
        visualActionText: value(i + "-visual") || null,
        dialogueText: value(i + "-line") || null,
        estimatedDurationMs: number(i + "-ms"),
        cliffhangerRefCode: value(i + "-hook") || null,
        cliffhangerPayoffEpisodeNo: optional(i + "-payoff"),
      }));
      load(await api.compileAndGate(projectId, {
        episodeId: number("episodeId"), expectedVersion: script?.scriptVersion ?? 0,
        targetDurationSec: number("duration"), newCharacterBudgetMax: number("characters"),
        newSceneBudgetMax: number("scenes"), newPropBudgetMax: number("props"), blocks,
      }));
    });
  }

  return (
    <section className="flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card p-4">
      <header className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="font-semibold">单集剧本校验</h2>
        {reload}
      </header>
      <div className="flex flex-wrap gap-2">
        <Button variant="outline" disabled={busy} onClick={() => load()}>新建</Button>
        {data?.scripts.map((item) => (
          <Button variant="secondary" key={item.id} disabled={busy} aria-pressed={item.id === script?.id}
            onClick={() => run(async () => load(await api.loadScript(projectId, item.episodeId)))}>
            分集 #{item.episodeId} · {scriptLabels[item.gateStatus]}
          </Button>
        ))}
      </div>
      <form key={generation} onSubmit={compile} onChange={() => setChanged(true)}
        className="grid min-w-0 items-start gap-4 lg:grid-cols-[minmax(0,2fr)_minmax(16rem,1fr)]">
        <fieldset disabled={busy} className="flex min-w-0 flex-col gap-3 p-1">
          <div className="grid min-w-0 gap-3 sm:grid-cols-2">
            <Field label="分镜分集编号" name="episodeId" type="number" min={1} readOnly={!!script}
              defaultValue={script?.episodeId} />
            <Field label="目标时长（秒）" name="duration" type="number" min={0.01} step="any"
              defaultValue={script?.targetDurationSec ?? 60} />
          </div>
          <div className="grid min-w-0 grid-cols-3 gap-3">
            <Field label="新角色上限" name="characters" type="number" min={0} defaultValue={script?.newCharacterBudgetMax ?? 2} />
            <Field label="新场景上限" name="scenes" type="number" min={0} defaultValue={script?.newSceneBudgetMax ?? 2} />
            <Field label="新道具上限" name="props" type="number" min={0} defaultValue={script?.newPropBudgetMax ?? 3} />
          </div>
          {rows.map((row, index) => (
            <ScriptBlock key={row.id} block={row.block} index={index} changed={() => setChanged(true)} remove={rows.length > 1 ? () => {
              setRows(rows.filter((r) => row.id !== r.id));
              setChanged(true);
            } : undefined} />
          ))}
          <Button type="button" variant="outline" disabled={rows.length >= 500} onClick={() => {
            setRows([...rows, { id: serial.current++ }]);
            setChanged(true);
          }}>
            <Plus />添加剧本块
          </Button>
        </fieldset>
        <aside className="flex min-w-0 flex-col gap-3 p-1 text-sm">
          <h3 className="font-medium">校验结果 {script && <Badge variant="outline">第 {script.scriptVersion} 版</Badge>}</h3>
          {script && result ? (
            <>
              <strong>{changed ? "修改待校验" : scriptLabels[script.gateStatus]}</strong>
              <p>口播 {script.totalDialogueChars} 字 · 预计 {script.estimatedSpeechSec} 秒</p>
              <p>新增角色 {script.actualNewCharacterCount} · 场景 {script.actualNewSceneCount} · 道具 {script.actualNewPropCount}</p>
              <p>连续对白最长 {script.maxConsecutiveStaticDialogueBlocks} 块 · 不可拍 {script.unshootableProseBlockCount} 块</p>
              {result.violations.map((issue) => <p className="text-destructive" key={issue}>{issue}</p>)}
              {(JSON.parse(script.retentionRiskWarningsJson) as string[]).map((risk) => (
                <p key={risk} className="text-muted-foreground">{risk}</p>
              ))}
              {result.extractionDraft.length > 0 && (
                <p>待提取资产 · {result.extractionDraft.map((item) => item.name).join("、")}</p>
              )}
              {locked && <p>已派生 {script.derivedBeatCount} 个节拍。保存修改将解除本集锁稿。</p>}
            </>
          ) : <p className="text-muted-foreground">填写剧本后保存并校验。</p>}
          {!changed && script?.gateStatus === "PASSED" && result?.violations.length === 0 ? (
            <>
              <p className="text-muted-foreground">管理员锁稿将按剧本顺序更新本集叙事节拍。</p>
              <Button type="button" disabled={busy} onClick={() => run(async () => {
                load(await api.lockAndDeriveScriptIr(projectId, { episodeId: script.episodeId, scriptVersion: script.scriptVersion }));
              })}><LockKeyhole />锁稿并派生</Button>
            </>
          ) : (
            <Button type="submit" disabled={busy || (locked && !changed)}>
              {busy ? "处理中…" : locked ? "解锁并重新校验" : "保存并校验"}
            </Button>
          )}
        </aside>
      </form>
      <ReviewAndGatewayForms projectId={projectId} state={state} />
    </section>
  );
}
