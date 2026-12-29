"use client";

import { useEffect, useState } from "react";
import { frameTimes } from "@/features/cuts/frame-strip";
import { Button } from "@/components/ui/button";
import { CaptionReview, type Caption } from "./caption-scan";
import type { Props, Take } from "./types";

interface Page {
  items: { id: string; sequence: number; result?: { cues?: Caption[] } }[];
  hasMore: boolean;
}

export function CaptionHistory({ api, take, seek }: Pick<Props, "api"> & { take: Take; seek: (ms: number) => void }) {
  const [records, setRecords] = useState<Page>();
  const [error, setError] = useState(false);
  const [before, setBefore] = useState(2147483647);
  const times = frameTimes(take.index);
  useEffect(() => {
    let active = true;
    void api.get<Page>(`/h3/takes/${take.takeId}/tracks?before=${before}`).then(value => {
      if (active) {
        setRecords(value);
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
  }, [api, before, take.takeId]);
  const results = records?.items.filter(item => item.result?.cues);
  return <section className="flex min-w-0 flex-col gap-3 p-1">
    <h3 className="font-semibold">字幕 OCR 记录</h3>
    {error ? <p role="alert">字幕记录读取失败，请重新打开。</p> : !records ? <p>正在读取字幕…</p>
      : results?.length ? results.map(job => <details key={job.id}>
        <summary className="cursor-pointer">第 {job.sequence} 次识别 · {job.result!.cues!.length} 句</summary>
        <CaptionReview cues={job.result!.cues!} times={times} seek={frame => seek(times[frame])} />
      </details>) : <p>本页没有字幕记录，可从原片选区识别。</p>}
    <div className="flex gap-2">
      {before < 2147483647 && <Button variant="outline" onClick={() => setBefore(2147483647)}>最新记录</Button>}
      {records?.hasMore && <Button variant="outline" onClick={() => setBefore(records.items.at(-1)!.sequence)}>更早记录</Button>}
    </div>
  </section>;
}
