"use client";

import { useEffect, useState, type FormEvent } from "react";
import { Archive, GitFork, ScrollText } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { projectApi, type Project } from "@/lib/api/project";
import { toastApiError } from "@/lib/api/toast-api-error";
import { supervisionPhase5bApi as api, type Category, type Overview, type VaultItem } from "@/lib/api/supervision-phase5b";
import { actionTargets, categoryLabels, isPreviousSeasonCandidate, parseBindings, positiveId, targetLabels } from "@/lib/supervision-phase5b-helpers";
import { useProject } from "../../project-context";
import { StudioPicker, useStudioOverview } from "./phase5b-controls";

type ActionProps = Pick<ReturnType<typeof useStudioOverview>, "busy" | "run"> & { projectId: number };

const field = "flex min-w-0 flex-col gap-2 text-sm";
const formStyle = "flex min-w-0 flex-col gap-4 rounded-lg border border-border/20 bg-background/70 p-4";

function PromoteForm({ projectId, busy, run }: ActionProps) {
  const [category, setCategory] = useState<Category>("CHARACTER_ANCHOR_MATRIX");
  const [source, setSource] = useState("");
  const [title, setTitle] = useState("");
  const [code, setCode] = useState("");
  const [tags, setTags] = useState("");
  const sourceId = positiveId(source);
  const validCode = /^[A-Za-z0-9_-]{1,64}$/.test(code);

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!sourceId || !validCode || !title.trim()) {
      return;
    }
    void run(() => api.promote(projectId, {
      assetCategory: category, sourceAssetId: sourceId, vaultCode: code, title: title.trim(),
      genreTags: tags.split(/[,，]/).map((tag) => tag.trim()).filter(Boolean),
    }), "已保存定稿快照");
  }

  return (
    <form onSubmit={submit} className={formStyle}>
      <h3 className="font-medium">晋升已签收或留存验证的资产</h3>
      <div className="grid min-w-0 gap-4 md:grid-cols-2">
        <div className={field}>
          资产类别
          <StudioPicker
            label="资产类别"
            value={category}
            disabled={busy}
            onChange={(next) => {
              setCategory(next);
              setSource("");
            }}
            items={(Object.keys(categoryLabels) as Category[]).map((value) => ({ value, label: categoryLabels[value] }))}
          />
        </div>
        <label className={field}>
          {category === "ACTION_MANGA_PRESET" ? "漫剧动效层" : categoryLabels[category]}编号
          <Input required inputMode="numeric" disabled={busy} value={source} onChange={(e) => setSource(e.target.value)}
            aria-invalid={!!source && !sourceId} />
          {source && !sourceId && <span className="text-destructive">请输入正整数编号</span>}
        </label>
        <label className={field}>
          金库编码
          <Input required maxLength={64} disabled={busy} value={code} onChange={(e) => setCode(e.target.value)}
            aria-invalid={!!code && !validCode} placeholder="字母、数字、下划线或短横线" />
          {code && !validCode && <span className="text-destructive">请使用字母、数字、下划线或短横线</span>}
        </label>
        <label className={field}>
          资产名称
          <Input required maxLength={160} disabled={busy} value={title} onChange={(e) => setTitle(e.target.value)} />
        </label>
      </div>
      <label className={field}>
        题材标签（选填）
        <Input disabled={busy} value={tags} onChange={(e) => setTags(e.target.value)} placeholder="多个标签用逗号分隔" />
      </label>
      <div>
        <Button type="submit" disabled={busy || !validCode || !sourceId || !title.trim()}>保存到金库</Button>
      </div>
    </form>
  );
}

function ForkForm({ item, projectId, busy, run }: ActionProps & { item: VaultItem }) {
  const [target, setTarget] = useState("");
  const [voice, setVoice] = useState("");
  const id = positiveId(target);
  const voiceShotId = positiveId(voice);
  const [chain, setChain] = useState("");
  const targetShotIds = chain ? actionTargets(chain, id) : undefined;
  return (
    <form
      className={formStyle}
      onSubmit={(event) => {
        event.preventDefault();
        if (id && (!voice || voiceShotId) && targetShotIds !== null) {
          void run(() => api.fork(projectId, {
            vaultItemId: item.id, targetId: id, voiceShotId: voiceShotId ?? undefined, targetShotIds,
          }), "已创建独立副本并记录来源");
        }
      }}
    >
      <h3 className="font-medium">克隆「{item.title}」到当前项目</h3>
      <label className={field}>
        目标{targetLabels[item.assetCategory]}编号
        <Input disabled={busy} inputMode="numeric" value={target} onChange={(e) => setTarget(e.target.value)}
          aria-invalid={!!target && !id} />
        {target && !id && <span className="text-destructive">请输入正整数编号</span>}
      </label>
      {item.assetCategory === "ACTION_MANGA_PRESET" && (
        <label className={field}>
          连续镜头编号（含动作链时必填）
          <Input disabled={busy} value={chain} onChange={(event) => setChain(event.target.value)}
            aria-invalid={targetShotIds === null} placeholder="按顺序填写，以逗号分隔" />
          {targetShotIds === null && <span className="text-destructive">请填写含目标镜头的 3 至 10 个不同编号</span>}
        </label>
      )}
      {item.assetCategory === "CHARACTER_ANCHOR_MATRIX" && (
        <label className={field}>
          表演谱接收镜头编号（含表演谱时必填）
          <Input disabled={busy} inputMode="numeric" value={voice} onChange={(e) => setVoice(e.target.value)}
            aria-invalid={!!voice && !voiceShotId} />
          {voice && !voiceShotId && <span className="text-destructive">请输入正整数编号</span>}
        </label>
      )}
      <div>
        <Button disabled={busy || !id || (!!voice && !voiceShotId) || targetShotIds === null} type="submit"><GitFork />创建副本</Button>
      </div>
    </form>
  );
}

function HandoverForm({ projectId, busy, run, projects, entry }: ActionProps & {
  projects: Project[]; entry: Overview["episodes"][number] | undefined;
}) {
  const [source, setSource] = useState<number | null>(null);
  const [previous, setPrevious] = useState<Overview>();
  const [loading, setLoading] = useState(false);
  const [bindings, setBindings] = useState("");
  const [confirmed, setConfirmed] = useState(false);
  const mapped = parseBindings(bindings);
  const final = previous?.episodes.at(-1);

  async function choose(next: number) {
    setConfirmed(false);
    setSource(next);
    setPrevious(undefined);
    setBindings("");
    setLoading(true);
    try {
      setPrevious(await api.overview(next));
    } catch (error) {
      toastApiError(error);
      setSource(null);
    } finally {
      setLoading(false);
    }
  }

  if (!entry || !projects.length) {
    return <p className="text-sm text-muted-foreground">{entry ? "当前空间暂无可选的上季项目" : "请先创建续季首集"}</p>;
  }

  return (
    <section className={formStyle}>
      <h3 className="font-medium">继承上季正史</h3>
      <div className={field}>
        上季项目
        <StudioPicker
          label="选择上季项目"
          disabled={busy || loading}
          value={source}
          items={projects.map((p) => ({ value: p.id, label: p.name }))}
          onChange={choose}
        />
      </div>
      {loading && <p role="status">正在读取终集…</p>}
      {previous && !final && <p>上季尚未创建分集</p>}
      {source && final && (
        <>
          <p className="text-sm">
            第 {final.number} 集「{final.title}」离场状态 → 第 {entry.number} 集「{entry.title}」入场状态
          </p>
          <label className={field}>
            指定对应对象（选填，每行一组）
            <Textarea
              disabled={busy || confirmed}
              value={bindings}
              onChange={(event) => setBindings(event.target.value)}
              aria-invalid={!mapped}
              placeholder="SHOT:12=SHOT:25"
            />
            {!mapped && <span className="text-destructive">请使用同一类型且不重复的对象编号</span>}
          </label>
          {confirmed ? (
            <>
              <p className="text-sm">将写入剧集圣经、锁定的世界状态、画风基准及避坑记录。首集已有正史时不能继承。</p>
              <div className="flex flex-wrap gap-2">
                <Button variant="outline" onClick={() => setConfirmed(false)} disabled={busy}>返回</Button>
                <Button
                  disabled={busy || !mapped}
                  onClick={() => mapped && run(() => api.handover(projectId, {
                    sourceProjectId: source, sourceFinalEpisodeId: final.id, targetEntryEpisodeId: entry.id, targetBindings: mapped,
                  }), "正史已交接")}
                >
                  确认交接
                </Button>
              </div>
            </>
          ) : (
            <div><Button disabled={!mapped} onClick={() => setConfirmed(true)}>核对交接</Button></div>
          )}
        </>
      )}
    </section>
  );
}

export function StudioIpVaultCanonHandoverPanel({ projectId }: { projectId: number }) {
  const { project } = useProject();
  const { data, busy, run, status } = useStudioOverview(projectId);
  const [projects, setProjects] = useState<Project[]>();
  const [projectError, setProjectError] = useState(false);
  const [loadAttempt, setLoadAttempt] = useState(0);
  const [mode, setMode] = useState<"browse" | "promote" | "handover">("browse");
  const [selected, setSelected] = useState<number>();
  useEffect(() => {
    if (!project || project.id !== projectId || !data?.vaultAvailable) {
      return;
    }
    let current = true;
    void projectApi.list().then((all) => {
      if (current) {
        setProjects(all.filter((p) => isPreviousSeasonCandidate(project, p)));
      }
    }).catch((error) => {
      if (current) {
        setProjectError(true);
        toastApiError(error);
      }
    });
    return () => {
      current = false;
    };
  }, [projectId, project, data?.vaultAvailable, loadAttempt]);

  if (!data) {
    return status;
  }
  if (!data.vaultAvailable) {
    return <p className="text-sm text-muted-foreground">请在同一归属空间（个人或当前团队）内选择有编辑权限的项目。</p>;
  }
  const item = data.vault.find((v) => v.id === selected);
  const props = { projectId, busy, run };
  return (
    <section className="flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <h2 className="mr-auto font-semibold">工作室 IP 金库 · {data.vault.length}</h2>
        <Button variant={mode === "browse" ? "secondary" : "ghost"} disabled={busy} onClick={() => setMode("browse")}>
          <Archive />浏览
        </Button>
        <Button variant={mode === "promote" ? "secondary" : "outline"} disabled={busy} onClick={() => setMode("promote")}>
          晋升资产
        </Button>
        <Button variant={mode === "handover" ? "secondary" : "outline"} disabled={busy} onClick={() => setMode("handover")}>
          <ScrollText />续季交接
        </Button>
      </div>
      {mode === "promote" && <PromoteForm {...props} />}
      {mode === "handover" && (projects
        ? <HandoverForm {...props} projects={projects} entry={data.episodes[0]} />
        : projectError
          ? <Button variant="outline" onClick={() => {
            setProjectError(false);
            setLoadAttempt((count) => count + 1);
          }}>重新加载项目</Button>
          : <p role="status">正在读取项目…</p>)}
      {mode === "browse" && (
        <>
          {!data.vault.length && <p className="text-sm text-muted-foreground">暂无金库资产，请先晋升已签收的资产。</p>}
          <ul className="divide-y divide-border/20">
            {data.vault.map((v) => (
              <li key={v.id} className="flex flex-wrap items-center justify-between gap-3 py-3">
                <div className="flex min-w-0 flex-col gap-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <strong className="break-all text-sm">{v.title}</strong>
                    <Badge variant="outline">{categoryLabels[v.assetCategory]}</Badge>
                    {v.genreTags.map((tag, i) => <Badge key={i} variant="secondary">{tag}</Badge>)}
                  </div>
                  <p className="break-all text-xs text-muted-foreground">
                    {v.vaultCode} · 来源项目 #{v.sourceProjectId} · 已克隆 {v.forkCount} 次
                    {v.provenRetentionScore != null && ` · 留存变化 ${v.provenRetentionScore}%`}
                  </p>
                </div>
                {v.sourceProjectId !== projectId && (
                  <Button variant="outline" disabled={busy} onClick={() => setSelected(v.id)}>克隆到本项目</Button>
                )}
              </li>
            ))}
          </ul>
          {item && <ForkForm key={item.id} {...props} item={item} />}
        </>
      )}
      {data.lineage.length > 0 && (
        <details className="text-sm">
          <summary className="cursor-pointer">项目溯源 · {data.lineage.length}</summary>
          {data.lineage.map((row) => (
            <p className="py-2 text-muted-foreground" key={row.id}>
              来源项目 #{row.sourceProjectId} · {row.lineageKind === "VAULT_ASSET_FORK"
                ? `金库资产 #${row.vaultItemId} 的副本`
                : `分集 #${row.sourceEpisodeId} → #${row.targetEntryEpisodeId}`}
            </p>
          ))}
        </details>
      )}
    </section>
  );
}
