import { sameTarget, type Candidate, type Edit, type Span } from "./api";

export type TakeInput = {
  target: Span;
  prompt: string;
  references: number[];
  guides: string;
  mode: string;
  seed: number | null;
};

export function overlaps(a: Span, b: Span) {
  return a.start < b.end && b.start < a.end;
}

export function splitAtCuts(target: Span, cuts: number[]) {
  const points = [target.start, ...cuts.filter((cut) => target.start < cut && cut < target.end), target.end];
  return points.slice(1).map((end, i) => ({ start: points[i], end }));
}

export function selectionConflict(target: Span, edits: Edit[], cuts: number[]) {
  return splitAtCuts(target, cuts).some((part) =>
    edits.some((edit) => !sameTarget(part, edit.target) && overlaps(part, edit.target)));
}

// 只批量选入没有歧义的可用片段，不替用户在同一区间的多个候选中作选择。
export function availableEdits(candidates: Candidate[], edits: Edit[], cuts: number[]) {
  const ready = candidates.filter((item) => item.state === "READY" && item.source
    && !edits.some((edit) => overlaps(item.target, edit.target))
    && !cuts.some((cut) => item.target.start < cut && cut < item.target.end)
    && (!item.index || item.inFrame + item.target.end - item.target.start <= item.index.frames));
  return ready.filter((item) => !ready.some((other) => other !== item && overlaps(other.target, item.target)))
    .map(({ id, target, inFrame }) => ({ candidateId: id, target, inFrame }))
    .sort((a, b) => a.target.start - b.target.start);
}
