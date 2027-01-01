import { useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { getApiErrorStatus } from "@/lib/api/api-error";
import type { CockpitApi, Draft, Episode, RuleView } from "@/lib/api/season-cockpit";
import { actions, field, Modal, useTask, problem } from "./shared";

function ids(value: string) {
  if (!value.trim()) {
    return [];
  }
  const values = value
    .trim()
    .split(/[,，\s]+/)
    .map(Number);
  if (!values.every((v) => Number.isSafeInteger(v) && v > 0)) {
    throw new Error("角色和场景编号需为正整数，以逗号分隔。");
  }
  return values;
}
export function Promotion({
  api,
  episodes,
  close,
  refresh,
}: {
  api: CockpitApi;
  episodes: Episode[];
  close: () => void;
  refresh: () => void;
}) {
  const [preview, setPreview] = useState<{ draft: Draft; view: RuleView }>();
  const [confirmed, setConfirmed] = useState(false);
  const { run, busy, errorNode } = useTask();
  const impact = preview?.view.blastRadius;
  function names(numbers: number[]) {
    return (
      numbers
        .map((id) => {
          const ep = episodes.find((e) => e.episodeId === id);
          return ep ? "第 " + ep.episodeNumber + " 集" : "#" + id;
        })
        .join("、") || "无"
    );
  }
  async function promote() {
    if (!confirmed || !preview) {
      return;
    }
    try {
      await api.promote(preview.draft, preview.view.blastRadius.blastRadiusDigest);
      toast.success("跨集规则已启用");
      refresh();
      close();
    } catch (error) {
      setConfirmed(false);
      if (getApiErrorStatus(error) === 409) {
        setPreview(undefined);
        throw new Error(problem(error) + "，请重新试算并确认。");
      }
      throw error;
    }
  }
  return (
    <Modal
      title="跨集推广规则"
      description="选择已复验的画框批注，试算后确认生效范围。"
      close={close}
      busy={busy}
    >
      <form
        hidden={!!preview}
        onSubmit={(event) => {
          event.preventDefault();
          const data = new FormData(event.currentTarget);
          const read = (name: string) => String(data.get(name)).trim();
          void run(async () => {
            const draft: Draft = {
              sourceKind: "CANVAS_REDLINE",
              sourceId: Number(read("annotation")),
              constraintText: read("constraint"),
              positiveExamples: [read("positive")],
              negativeExamples: [read("negative")],
              characterIds: ids(read("characters")),
              sceneIds: ids(read("scenes")),
              effectiveFromEpisode: Number(read("from")),
              effectiveToEpisode: Number(read("to")),
            };
            setPreview({ draft, view: await api.dryRun(draft) });
          });
        }}
      >
        <fieldset disabled={busy} className="grid min-w-0 gap-4 sm:grid-cols-2">
          <label className={field}>
            批注编号
            <Input required min={1} type="number" name="annotation" />
          </label>
          <label className={field}>
            规则约束
            <Input required name="constraint" />
          </label>
          <label className={field}>
            正例
            <Input required name="positive" />
          </label>
          <label className={field}>
            反例
            <Input required name="negative" />
          </label>
          <label className={field}>
            角色编号（选填）
            <Input name="characters" />
          </label>
          <label className={field}>
            场景编号（选填）
            <Input name="scenes" />
          </label>
          <label className={field}>
            起始集
            <Input required type="number" min={1} name="from" />
          </label>
          <label className={field}>
            结束集
            <Input required type="number" min={1} name="to" />
          </label>
          <Button type="submit">试算影响范围</Button>
        </fieldset>
      </form>
      {impact && (
        <>
          <p>
            影响 {names(impact.affectedUnfrozenEpisodeIds)} · {impact.affectedShotCount} 镜 · 预计新增{" "}
            {impact.estimatedIncrementalUnits} 点
          </p>
          <p>保护范围 {names(impact.protectedFrozenEpisodeIds)}。已冻结（FROZEN）分集不会自动失效。</p>
          <p className="break-all text-xs text-muted-foreground">试算摘要 {impact.blastRadiusDigest}</p>
          <label className={actions}>
            <input
              type="checkbox"
              disabled={busy}
              checked={confirmed}
              onChange={(e) => setConfirmed(e.target.checked)}
            />
            已核对影响范围和预计用量
          </label>
          <div className={actions}>
            <Button
              variant="outline"
              disabled={busy}
              onClick={() => {
                setConfirmed(false);
                setPreview(undefined);
              }}
            >
              修改范围
            </Button>
            <Button disabled={busy || !confirmed} onClick={() => run(promote)}>
              确认推广
            </Button>
          </div>
        </>
      )}
      {errorNode}
    </Modal>
  );
}
