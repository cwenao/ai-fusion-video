import { Input } from "@/components/ui/input";
import {
  Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue,
} from "@/components/ui/select";
import type { Span } from "./api";

export function Choice({ label, items, value, onChange, disabled }: {
  label: string;
  items: { value: string; label: string }[];
  value: string | null;
  onChange: (value: string) => void;
  disabled?: boolean;
}) {
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <span className="text-xs text-muted-foreground">{label}</span>
      <Select items={items} value={value} disabled={disabled} onValueChange={(next) => {
        if (next !== null) {
          onChange(next);
        }
      }}>
        <SelectTrigger className="w-full" aria-label={label}>
          <SelectValue placeholder="请选择" />
        </SelectTrigger>
        <SelectContent>
          <SelectGroup>
            {items.map((item) => <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>)}
          </SelectGroup>
        </SelectContent>
      </Select>
    </div>
  );
}

export function FrameField({ label, value, min, max, onChange, disabled }: {
  label: string;
  value: number;
  min: number;
  max: number;
  onChange: (value: number) => void;
  disabled?: boolean;
}) {
  return (
    <label className="flex min-w-0 flex-col gap-2 text-xs text-muted-foreground">
      {label}
      <Input type="number" min={min} max={max} step={1} value={Number.isFinite(value) ? value : ""}
        aria-invalid={!Number.isInteger(value) || value < min || value > max} disabled={disabled}
        onChange={(event) => onChange(event.target.valueAsNumber)} />
    </label>
  );
}

export function validSpan(span: Span, work: Span) {
  return Number.isInteger(span.start) && Number.isInteger(span.end) && span.start >= work.start
    && span.end <= work.end && span.start < span.end;
}

export function FrameRange({ value, work, onChange, disabled }: {
  value: Span;
  work: Span;
  onChange: (span: Span) => void;
  disabled?: boolean;
}) {
  return (
    <div className="grid min-w-0 grid-cols-2 gap-3">
      <FrameField label="入点（含）" value={value.start} min={work.start} max={(Number.isInteger(value.end) ? Math.min(value.end, work.end) : work.end) - 1}
        disabled={disabled} onChange={(start) => onChange({ ...value, start })} />
      <FrameField label="出点（不含）" value={value.end} min={(Number.isInteger(value.start) ? Math.max(value.start, work.start) : work.start) + 1} max={work.end}
        disabled={disabled} onChange={(end) => onChange({ ...value, end })} />
      {!validSpan(value, work) && (
        <p role="alert" className="col-span-2 text-xs text-destructive">
          入点须早于出点，范围为 {work.start} 至 {work.end}。
        </p>
      )}
    </div>
  );
}
