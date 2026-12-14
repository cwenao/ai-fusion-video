import { Loader2 } from "lucide-react";
import { Button } from "@/components/ui/button";

export function DashboardQueryStatus({
  label,
  loading,
  retry,
}: {
  label: string;
  loading: boolean;
  retry: () => void;
}) {
  return (
    <div
      role="status"
      className="flex min-h-28 items-center justify-center gap-2 rounded-xl border border-border/30 bg-card/50 p-4 text-sm text-muted-foreground backdrop-blur-sm"
    >
      {loading ? (
        <>
          <Loader2 className="size-4 animate-spin" />
          正在加载{label}
        </>
      ) : (
        <>
          {label}加载失败
          <Button variant="outline" size="xs" onClick={retry}>重试</Button>
        </>
      )}
    </div>
  );
}
