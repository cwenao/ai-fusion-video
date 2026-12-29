"use client";

import { useEffect, useState } from "react";
import { AudioLines, Captions } from "lucide-react";
import { useEditorHost } from "@/components/editor-host/editor-host";
import { Button } from "@/components/ui/button";
import { Sheet, SheetContent, SheetHeader, SheetTitle } from "@/components/ui/sheet";
import { storyboardApi, type StoryboardScene } from "@/lib/api/storyboard";
import { Workspace } from "../../studio/production/_components/production-workspace";
import { StudioPicker } from "./phase5b-controls";

export function ScreeningDrawer({ project, episode }: { project: number; episode: number }) {
  const host = useEditorHost();
  const [mode, setMode] = useState<"audio" | "ocr">();
  const [scenes, setScenes] = useState<StoryboardScene[]>();
  const [selected, setSelected] = useState<number>();
  const [error, setError] = useState(false);
  useEffect(() => {
    if (!mode) {
      return;
    }
    let active = true;
    void storyboardApi.listScenesByEpisode(episode).then(rows => {
      if (active) {
        setScenes(rows);
        setError(false);
      }
    }).catch(() => {
      if (active) {
        setError(true);
      }
    });
    return () => {
      active = false;
    };
  }, [episode, mode]);
  const scene = scenes?.find(row => row.id === selected) ?? scenes?.[0];
  return <Sheet open={!!mode} onOpenChange={open => {
    if (!open) {
      setMode(undefined);
    }
  }}>
    <div className="flex flex-wrap gap-2">
      <Button variant="outline" onClick={() => setMode("audio")}><AudioLines />64 轨混音</Button>
      <Button variant="outline" onClick={() => setMode("ocr")}><Captions />字幕 OCR 校对</Button>
    </div>
    <SheetContent className="overflow-y-auto data-[side=right]:w-full data-[side=right]:sm:max-w-6xl">
      <SheetHeader><SheetTitle>{mode === "audio" ? "波形与混音复核" : "字幕识别与定位"}</SheetTitle></SheetHeader>
      <div className="flex min-w-0 flex-col gap-4 p-4">
        {error ? <p role="alert">场次读取失败，请重新打开。</p>
          : !host?.policy ? <p>{host?.failure || "正在读取项目权限…"}</p>
          : host.policy.mode === "LEGACY" ? <p>当前项目尚未启用制剧工作台</p>
          : !scenes ? <p>正在读取场次…</p> : !scene ? <p>当前分集暂无场次</p> : mode && <>
            <StudioPicker label="复核场次" items={scenes.map(s => ({ value: s.id,
              label: s.sceneHeading || s.sceneNumber || "场次 #" + s.id }))} value={scene.id} onChange={setSelected} />
            <Workspace key={scene.id} host={host} project={String(project)} scene={String(scene.id)}
              version={String(scene.version)} focusPlan={0} task={null} screening={mode} />
          </>}
      </div>
    </SheetContent>
  </Sheet>;
}
