"use client";

import { useCallback, useEffect, useState } from "react";
import { Input } from "@/components/ui/input";
import { Button } from "@/components/ui/button";
import { ManagedVideo } from "@/components/media/managed-video";
import { http } from "@/lib/api/client";
import { toastApiError } from "@/lib/api/toast-api-error";
import { StudioPicker } from "./phase5b-controls";

interface Entry {
  layer: string;
  subject: string;
  modality: string;
  modelId: string;
}
interface Pending {
  reportId: number;
  shotId: number;
  mediaResourceId: string;
  strataJson: string;
}
interface Calibration {
  stratum: string;
  sampleCount: number;
  falsePassRate: number | null;
  falseRejectRate: number | null;
  state: string;
}
const layers = [
  { value: "PERMIT", label: "项目许可" }, { value: "ROLE", label: "角色默认" },
  { value: "PROJECT", label: "项目默认" }, { value: "USER", label: "个人默认" }, { value: "SYSTEM", label: "系统默认" },
];

export function PolicyCalibration({ projectId }: { projectId: number }) {
  const policies = `/api/supervision/projects/${projectId}/model-policies`;
  const labels = `/api/projects/${projectId}/supervision/phase2b/blind-labels`;
  const [layer, setLayer] = useState("PERMIT");
  const [modality, setModality] = useState("VIDEO");
  const [entries, setEntries] = useState<Entry[]>();
  const [samples, setSamples] = useState<Pending[]>([]);
  const [results, setResults] = useState<Calibration[]>([]);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const load = useCallback(async () => {
    const [list, pending, calibration] = await Promise.all([
      http.get<never, Entry[]>(policies), http.get<never, Pending[]>(labels + "/pending"),
      http.get<never, Calibration[]>(labels),
    ]);
    setEntries(list);
    setSamples(pending);
    setResults(calibration);
    setFailed(false);
  }, [policies, labels]);
  useEffect(() => {
    void load().catch(() => setFailed(true));
  }, [load]);
  async function save(action: () => Promise<unknown>) {
    setBusy(true);
    try {
      await action();
      await load();
    } catch (error) {
      toastApiError(error);
    } finally {
      setBusy(false);
    }
  }
  if (failed) {
    return <p role="alert">策略和盲标读取失败，请核对项目管理权限后重新打开。</p>;
  }
  if (!entries) {
    return <p role="status">正在读取策略…</p>;
  }
  const sample = samples[0];
  return (
    <section className="flex min-w-0 flex-col gap-4 p-1">
      <h2 className="font-semibold">分层模型策略</h2>
      {entries.map(item => <p key={item.layer + item.subject + item.modality}>
        {item.layer} · {item.subject} · {item.modality} · 模型 #{item.modelId}
      </p>)}
      <form className="flex min-w-0 flex-wrap items-end gap-2" onSubmit={event => {
        event.preventDefault();
        const values = new FormData(event.currentTarget);
        const modelId = String(values.get("modelId"));
        const subject = layer === "PERMIT" ? modelId : values.get("subject") ?? "*";
        void save(() => http.put(policies, { layer, modality, modelId, subject }));
      }}>
        <StudioPicker value={layer} items={layers} label="策略层级" onChange={setLayer} disabled={busy} />
        <StudioPicker value={modality} label="媒体类型" onChange={setModality} disabled={busy}
          items={[{ value: "IMAGE", label: "图片" }, { value: "VIDEO", label: "视频" }]} />
        {(layer === "USER" || layer === "ROLE") && <label className="flex min-w-0 flex-col gap-2">
          {layer === "USER" ? "用户编号" : "角色编码"}<Input required disabled={busy} name="subject" />
        </label>}
        <label className="flex min-w-0 flex-col gap-2">
          模型编号<Input required disabled={busy} name="modelId" pattern="[1-9][0-9]*" className="user-invalid:border-destructive" />
        </label>
        <Button disabled={busy} type="submit">保存策略</Button>
      </form>
      <h2 className="font-semibold">四维盲标校准</h2>
      {sample ? <>
        <ManagedVideo controls className="w-full rounded-lg" src={`media://${sample.mediaResourceId}`} />
        <div className="flex flex-wrap items-center gap-2">
          镜头 #{sample.shotId}
          {[true, false].map(truth => <Button key={String(truth)} disabled={busy} variant="outline"
            onClick={() => save(() => http.post(labels, {
              reportId: sample.reportId, truth, strata: JSON.parse(sample.strataJson),
            }))}>{truth ? "通过" : "驳回"}</Button>)}
        </div>
      </> : <p>暂无待盲标镜头</p>}
      {results.map(row => <p key={row.stratum} className="break-words">
        {row.stratum} · {row.state} · {row.sampleCount} 样本 · 误放 {row.falsePassRate ?? "—"} · 误拒 {row.falseRejectRate ?? "—"}
      </p>)}
    </section>
  );
}
