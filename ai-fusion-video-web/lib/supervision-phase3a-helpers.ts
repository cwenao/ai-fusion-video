export interface TensionPoint {
  tensionScore: number;
  beatOrder: number;
}

export function buildHeartbeatSvgPolyline(
  points: TensionPoint[],
  width: number,
  height: number,
  pad = 8,
): string {
  if (points.length === 0) {
    return "";
  }
  const usableW = Math.max(1, width - pad * 2);
  const usableH = Math.max(1, height - pad * 2);
  return points
    .map((pt, idx) => {
      const ratio = points.length === 1 ? 0.5 : idx / (points.length - 1);
      const x = pad + ratio * usableW;
      const clamped = Math.max(0, Math.min(100, pt.tensionScore));
      const y = pad + (1 - clamped / 100) * usableH;
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    })
    .join(" ");
}

export function classifyRetentionReadiness(score: number): {
  level: "STRONG" | "WATCH" | "CRITICAL";
  label: string;
} {
  if (score >= 85) {
    return { level: "STRONG", label: "高留存就绪" };
  }
  if (score >= 60) {
    return { level: "WATCH", label: "节奏待补强" };
  }
  return { level: "CRITICAL", label: "流失高风险" };
}

export function formatMsRange(startMs: number, endMs: number): string {
  const safeStart = Math.max(0, startMs);
  const safeEnd = Math.max(safeStart, endMs);
  return `${(safeStart / 1000).toFixed(2)}s - ${(safeEnd / 1000).toFixed(2)}s`;
}

export function evaluateLoudnessTargetStatus(
  measuredLufs: number | null,
  targetLufs = -14.0,
  tolerance = 3.0,
): { passed: boolean; deltaDb: number | null; label: string } {
  if (measuredLufs == null || !Number.isFinite(measuredLufs)) {
    return { passed: false, deltaDb: null, label: "待测量" };
  }
  const delta = Math.round((measuredLufs - targetLufs) * 100) / 100;
  const passed = Math.abs(delta) <= tolerance;
  return {
    passed,
    deltaDb: delta,
    label: passed ? "达标" : "偏离目标",
  };
}

export function describePropSide(propScreenSide: string): string {
  switch (propScreenSide) {
    case "VIEWER_LEFT_SIDE":
      return "画面左侧";
    case "VIEWER_RIGHT_SIDE":
      return "画面右侧";
    case "VIEWER_NEAR_CAMERA":
      return "近镜头侧";
    case "VIEWER_FAR_FROM_CAMERA":
      return "远镜头侧";
    case "BOTH_HANDS_CENTER":
      return "双手居中";
    default:
      return "无持物";
  }
}

export function parseCsvTokens(raw: string): string[] {
  return raw
    .split(/[,，]/)
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
}
