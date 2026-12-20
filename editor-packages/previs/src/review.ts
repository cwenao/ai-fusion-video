// 审阅字幕仅在审阅片的输出画布绘制。原始三维画布与动作段编码不经过这里。
export class CaptionError extends Error {}

export function subtitlePages(text: string, width: (line: string) => number, durationMs: number) {
  const content = text.trim().replace(/\s+/gu, " ")
  if (!content) {
    throw new CaptionError()
  }
  const lines: string[] = []
  const segments = new Intl.Segmenter("zh", { granularity: "grapheme" })
  let line = ""
  for (const { segment } of segments.segment(content)) {
    const next = line + segment
    if (width(next) <= 1120) {
      line = next
    } else {
      if (!line || width(segment) > 1120) {
        throw new CaptionError()
      }
      lines.push(line.trimEnd())
      line = segment.trimStart()
    }
  }
  if (line) {
    lines.push(line)
  }
  const pages: string[][] = []
  for (let i = 0; i < lines.length; i += 2) {
    pages.push(lines.slice(i, i + 2))
  }
  if (pages.length > 1 && durationMs < pages.length * 1000) {
    throw new CaptionError()
  }
  return pages
}

export function reviewOverlay(shotId: string, action: string, durationMs: number) {
  const sheet = document.createElement("canvas")
  sheet.width = 1280
  sheet.height = 720
  const context = sheet.getContext("2d", { alpha: false })!
  const font = "600 34px system-ui, sans-serif"
  context.font = font
  const pages = subtitlePages(action, text => context.measureText(text).width, durationMs)
  return (source: HTMLCanvasElement, progress: number) => {
    context.drawImage(source, 0, 0)
    const page = pages[Math.min(pages.length - 1, Math.floor(progress * pages.length))]
    const label = "审阅 · 镜头 " + shotId
    context.font = "600 22px system-ui, sans-serif"
    context.fillStyle = "rgba(0,0,0,0.7)"
    context.fillRect(32, 28, Math.ceil(context.measureText(label).width) + 32, 44)
    context.fillRect(48, 662 - page.length * 48, 1184, page.length * 48 + 20)
    context.fillStyle = "white"
    context.textAlign = "left"
    context.textBaseline = "middle"
    context.fillText(label, 48, 50)
    context.font = font
    context.textAlign = "center"
    for (const [i, line] of page.entries()) {
      context.fillText(line, 640, 648 - (page.length - 1 - i) * 48)
    }
    return sheet
  }
}
