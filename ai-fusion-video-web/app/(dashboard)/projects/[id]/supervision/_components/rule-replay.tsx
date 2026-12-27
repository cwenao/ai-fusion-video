"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { directorApi, type Replay, type Rule } from "@/lib/api/supervision-director";
import { supervisionPhase3bApi, type ScreeningNoteView } from "@/lib/api/supervision-phase3b";
import { toastApiError } from "@/lib/api/toast-api-error";
import type { PanelProps } from "./director-panels";

interface Props {
  projectId: number;
  reload: () => Promise<void>;
  canManage: boolean;
}

function ReplayDetails({ projectId, canManage, reload, value }: Props & { value: Replay }) {
  const [busy, setBusy] = useState(false);
  const [updated, setUpdated] = useState<Rule>();
  const rule = updated ?? value.rule;
  return (
    <div className="flex flex-col gap-3 rounded-lg border border-border/20 bg-background/70 p-3 text-sm">
      <h3 className="font-medium">{rule.constraintText} · 第 {rule.effectiveFromEpisode}–{rule.effectiveToEpisode} 集</h3>
      <p>历史已签镜 · 可能误伤 {value.potentialFalseImpactShots.length} 镜</p>
      <ul>
        {value.potentialFalseImpactShots.map(item => <li key={item.shotId}>
          {item.shotNumber} · v{item.targetVersion} · {item.lockState} · {item.reason}
        </li>)}
      </ul>
      {rule.status === "DRAFT_REPLAYED" && canManage && <Button disabled={busy} onClick={async () => {
        setBusy(true);
        try {
          const next = await directorApi(projectId).change(rule, "activate", value.replayDigest);
          setUpdated(next.rule);
          await reload();
        } catch (error) {
          toastApiError(error);
        } finally {
          setBusy(false);
        }
      }}>确认加版生效（仅约束后续）</Button>}
      {rule.status === "ACTIVE" && <p role="status">已生效 · v{rule.version}</p>}
    </div>
  );
}

export function RuleReplay(props: Props & { id: number }) {
  const [value, setValue] = useState<Replay>();
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let active = true;
    void directorApi(props.projectId).replay(props.id).then(next => {
      if (active) {
        setValue(next);
      }
    }).catch(() => {
      if (active) {
        setFailed(true);
      }
    });
    return () => {
      active = false;
    };
  }, [props.projectId, props.id]);
  return value ? <ReplayDetails {...props} value={value} /> : <p>{failed ? "回放加载失败，请重新打开" : "读取历史镜…"}</p>;
}

const fields = [
  ["constraintText", "约束内容"], ["positive", "正例"], ["negative", "反例"],
  ["characterIds", "角色编号（逗号分隔，可选）"], ["sceneIds", "场景编号（逗号分隔，可选）"],
  ["from", "起始集"], ["to", "截止集"],
];

export function CritiqueRules({ projectId, data, reload, annotation }: PanelProps & { annotation?: number }) {
  const [notes, setNotes] = useState<ScreeningNoteView[]>();
  const [note, setNote] = useState<ScreeningNoteView>();
  const [value, setValue] = useState<Replay>();
  const [busy, setBusy] = useState(false);
  const active = data.rules.filter(rule => rule.status === "ACTIVE");
  const api = directorApi(projectId);
  const form = useRef<HTMLFormElement>(null);
  const props = { projectId, reload, canManage: data.overview.canManage };
  useEffect(() => {
    if (annotation) {
      form.current?.querySelector("input")?.focus();
    }
  }, [annotation]);
  async function draft(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formData = new FormData(event.currentTarget);
    const text = (key: string) => String(formData.get(key)).trim();
    const ids = (key: string) => {
      if (!text(key)) {
        return [];
      }
      const items = text(key).split(/[,，]/).map(Number);
      if (items.some(id => !Number.isSafeInteger(id) || id <= 0)) {
        throw new Error("角色和场景编号须为正整数");
      }
      return items;
    };
    setBusy(true);
    try {
      const result = await api.draft({
        sourceKind: note ? "SCREENING_NOTE" : "CANVAS_REDLINE", sourceId: note?.id ?? annotation,
        constraintText: text("constraintText"), positiveExamples: [text("positive")], negativeExamples: [text("negative")],
        characterIds: ids("characterIds"), sceneIds: ids("sceneIds"),
        effectiveFromEpisode: +text("from"), effectiveToEpisode: +text("to"),
      });
      setValue(result);
      await reload();
    } catch (error) {
      toastApiError(error);
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="flex flex-col gap-3 rounded-xl border border-border/30 bg-card p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="font-semibold">批注与导演规则 · {active.length} 条生效</h2>
        {data.overview.canEdit && <Button variant="outline" disabled={busy} onClick={async () => {
          try {
            const result = await supervisionPhase3bApi.getScreeningWorkspace(projectId, { episodeId: data.episode });
            setNotes(result.recentNotes);
          } catch (error) {
            toastApiError(error);
          }
        }}>读取看片批注</Button>}
      </div>
      {notes?.length === 0 && <p>暂无看片批注</p>}
      {notes?.map(item => <div key={item.id} className="flex flex-wrap items-center gap-2 text-sm">
        <span>#{item.id} · {item.directorComment}</span>
        <Button variant="outline" disabled={busy} onClick={() => {
          setNote(item);
          setValue(undefined);
        }}>草拟为规则</Button>
      </div>)}
      {(note || annotation) && !value && <form ref={form} key={note?.id ?? annotation} onSubmit={draft}
        className="flex min-w-0 flex-col gap-3 p-1">
        <h3>{note ? `看片批注 #${note.id}` : `画框批注 #${annotation}`}</h3>
        <div className="grid min-w-0 gap-3 sm:grid-cols-2">
          {fields.map(([name, label]) => {
            const numeric = name === "from" || name === "to";
            return <label key={name} className="flex min-w-0 flex-col gap-2 text-sm">
              {label}
              <Input name={name} required={!name.endsWith("Ids")} type={numeric ? "number" : "text"}
                min={numeric ? 1 : undefined} disabled={busy} defaultValue={name === "constraintText" ? note?.directorComment : ""}
                className="user-invalid:border-destructive" />
            </label>;
          })}
        </div>
        <Button disabled={busy} type="submit">保存草稿并回放历史镜</Button>
      </form>}
      {value && <ReplayDetails key={value.rule.id} {...props} value={value} />}
      {active.map(rule => <div className="flex flex-wrap items-center justify-between gap-2 text-sm" key={rule.id}>
        <span>{rule.constraintText} · v{rule.version} · 第 {rule.effectiveFromEpisode}–{rule.effectiveToEpisode} 集</span>
        {props.canManage && <Button variant="destructive-ghost" disabled={busy} onClick={async () => {
          setBusy(true);
          try {
            await api.change(rule, "revoke");
            if (value?.rule.id === rule.id) {
              setValue(undefined);
              setNote(undefined);
            }
            await reload();
          } catch (error) {
            toastApiError(error);
          } finally {
            setBusy(false);
          }
        }}>一键撤销</Button>}
      </div>)}
    </section>
  );
}
