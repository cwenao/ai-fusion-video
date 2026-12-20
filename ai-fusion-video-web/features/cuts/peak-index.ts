// 原片索引以 20 ms 为最小单位。倍增缓存每段绝对峰值，窗口边缘只取相交的原始采样块。
export function peakIndex(peaks: number[]) {
  const levels = [peaks]
  while (levels.at(-1)!.length > 1) {
    const source = levels.at(-1)!
    const pairs: number[] = []
    for (let i = 0; i + 1 < source.length; i += 2) {
      pairs.push(Math.max(source[i], source[i + 1]))
    }
    levels.push(pairs)
  }
  function maximum(from: number, to: number) {
    let best = 0
    let level = 0
    let left = Math.max(0, Math.floor(from / 20))
    let right = Math.min(peaks.length, Math.ceil(to / 20))
    while (left < right) {
      if (left % 2) {
        best = Math.max(best, levels[level][left++])
      }
      if (right % 2) {
        best = Math.max(best, levels[level][--right])
      }
      left /= 2
      right /= 2
      level++
    }
    return best
  }
  return (startMs: number, lengthMs: number, bars: number) => {
    if (!Number.isInteger(bars) || bars < 1 || !(lengthMs > 0) || !Number.isFinite(startMs + lengthMs)) {
      throw new Error("请选择有效的波形范围")
    }
    return Array.from({ length: bars }, (_, i) =>
      maximum(startMs + i * lengthMs / bars, startMs + (i + 1) * lengthMs / bars))
  }
}
