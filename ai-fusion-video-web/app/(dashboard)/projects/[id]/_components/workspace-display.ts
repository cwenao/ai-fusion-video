export function formatTime(iso: string) {
  const d = new Date(iso);
  const now = new Date();
  const diff = now.getTime() - d.getTime();
  const mins = Math.floor(diff / 60000);
  if (mins < 1) {
    return "刚刚";
  }
  if (mins < 60) {
    return `${mins} 分钟前`;
  }
  const hours = Math.floor(mins / 60);
  if (hours < 24) {
    return `${hours} 小时前`;
  }
  const days = Math.floor(hours / 24);
  if (days < 30) {
    return `${days} 天前`;
  }
  return d.toLocaleDateString("zh-CN");
}

export const parsingStatusMap: Record<number, { label: string; cls: string }> = {
  0: {
    label: "待解析",
    cls: "text-muted-foreground bg-muted/50 border-border/30",
  },
  1: {
    label: "解析中",
    cls: "text-blue-400 bg-blue-500/10 border-blue-500/20",
  },
  2: {
    label: "已完成",
    cls: "text-green-400 bg-green-500/10 border-green-500/20",
  },
  3: {
    label: "解析失败",
    cls: "text-destructive bg-destructive/10 border-destructive/20",
  },
};

export const storyboardStatusMap: Record<number, { label: string; cls: string }> = {
  0: {
    label: "草稿",
    cls: "text-muted-foreground bg-muted/50 border-border/30",
  },
  1: {
    label: "进行中",
    cls: "text-blue-400 bg-blue-500/10 border-blue-500/20",
  },
  2: {
    label: "已完成",
    cls: "text-green-400 bg-green-500/10 border-green-500/20",
  },
};
