import { displaySpan, sameTarget, type Span } from "./api";
import { validSpan } from "./controls";

export function FrameTrack({ title, segments, work, target, onSelect }: {
  title: "计划" | "实测" | "待拍" | "试剪";
  segments: Span[];
  work: Span;
  target: Span;
  onSelect: (span: Span) => void;
}) {
  const scale = 100 / (work.end - work.start);
  function position(span: Span) {
    return { left: `${(span.start - work.start) * scale}%`, width: `${(span.end - span.start) * scale}%` };
  }
  return (
    <div className="grid min-w-0 grid-cols-[auto_minmax(0,1fr)] items-center gap-3 text-xs">
      <span className="text-muted-foreground">{title}</span>
      {segments.length ? (
        <div className="relative h-8 rounded-lg bg-muted/40">
          {segments.map((span, i) => (
            <button key={span.start} type="button" title={displaySpan(span)}
              aria-pressed={sameTarget(span, target)} aria-label={`${title} ${displaySpan(span)}`}
              className={`absolute inset-y-0 min-w-1 truncate rounded-lg border border-background text-center tabular-nums
                outline-none focus-visible:z-10 focus-visible:ring-2 focus-visible:ring-ring hover:bg-primary/25
                aria-pressed:bg-primary aria-pressed:text-primary-foreground ${title === "计划" ? "bg-muted" : "bg-primary/10"}`}
              style={position(span)} onClick={() => onSelect(span)}>
              {title === "计划" || title === "实测" ? `镜 ${i + 1}` : i + 1}
            </button>
          ))}
          {validSpan(target, work) && (
            <span aria-hidden className="pointer-events-none absolute inset-y-0 min-w-1 rounded-lg border border-primary/50 bg-primary/10"
              style={position(target)} />
          )}
        </div>
      ) : <span className="leading-6 text-muted-foreground">无可用帧区间</span>}
    </div>
  );
}
