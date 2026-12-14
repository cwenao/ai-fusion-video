"use client";

import { CheckCircle2, Copy, ExternalLink, Loader2, LogIn, RefreshCw, Terminal } from "lucide-react";
import Link from "next/link";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Dialog, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DialogContent } from "@/components/shared/dialog-content";
import { DialogScrollBody } from "@/components/shared/dialog-scroll-body";
import { useCodexLogin } from "../_hooks/use-codex-login";

interface LocalAgentDialogProps {
  configuredId: number | undefined;
  onClose: () => void;
  onLocate: (id: number) => void;
  onAdded: (id: number) => Promise<void>;
}

export function LocalAgentDialog({ configuredId, onClose, onLocate, onAdded }: LocalAgentDialogProps) {
  const { confirm } = useConfirm();
  const { discovery, device, action, error, refresh, startLogin, cancelLogin, logout, addCodex } = useCodexLogin();
  const ready = discovery?.status === "ready";
  const disabled = discovery?.status === "disabled";
  const busy = action !== null;
  const status = ready
    ? configuredId !== undefined ? "已登录 · 已配置" : "已登录"
    : discovery?.message;

  async function confirmLogout() {
    const ok = await confirm({
      title: "退出 Codex 登录？",
      description: "所有用户都将暂时无法调用本地 Codex。模型配置会保留，重新登录后可继续使用。",
      variant: "destructive",
      confirmText: "退出登录",
    });
    if (ok) {
      await logout();
    }
  }

  async function copyCode(code: string) {
    try {
      await navigator.clipboard.writeText(code);
      toast.success("已复制设备码");
    } catch {
      toast.error("无法访问剪贴板，请选中设备码手动复制");
    }
  }

  return (
    <Dialog open onOpenChange={(open) => {
      if (open || (busy && action !== "reading")) {
        return;
      }
      if (device) {
        void cancelLogin(device.loginId, onClose);
      } else {
        onClose();
      }
    }}>
      <DialogContent className="flex max-h-[calc(100vh-2rem)] flex-col overflow-hidden">
        <DialogHeader className="shrink-0">
          <DialogTitle>发现本地 Agent</DialogTitle>
          <DialogDescription>所有用户共用本地 Codex 的账号额度。</DialogDescription>
        </DialogHeader>

        <DialogScrollBody className="flex flex-col gap-4">
          <div className="flex items-start gap-3">
            <Terminal className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden />
            <div className="flex min-w-0 flex-1 flex-col gap-1">
              <div className="flex flex-wrap items-baseline gap-2">
                <p className="font-medium">Codex</p>
                {discovery?.version && <span className="text-xs text-muted-foreground">v{discovery.version}</span>}
              </div>
              <p className="flex items-center gap-1 text-muted-foreground" role="status">
                {ready && <CheckCircle2 className="size-4" aria-hidden />}
                {action === "reading" ? "正在检测…" : device ? "等待授权…" : status}
              </p>
            </div>
            {ready && (
              <Button type="button" variant="destructive-ghost" onClick={confirmLogout} disabled={busy}>
                {action === "loggingOut" ? "正在退出…" : "退出登录"}
              </Button>
            )}
          </div>

          {device && (
            <div className="flex flex-col gap-3">
              <p>前往 OpenAI 授权页，登录 ChatGPT 后输入设备码。</p>
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 p-3">
                <code className="select-all text-lg font-semibold tracking-wider">{device.userCode}</code>
                <Button type="button" variant="ghost" onClick={() => copyCode(device.userCode)} disabled={busy}>
                  <Copy />
                  复制设备码
                </Button>
              </div>
              <p className="text-xs text-muted-foreground">
                请勿分享设备码。如无法授权，请在 ChatGPT 安全设置或工作空间权限中启用设备代码登录。
              </p>
            </div>
          )}
          {error && <p className="text-destructive" role="alert">{error}</p>}
        </DialogScrollBody>

        <DialogFooter className="shrink-0">
          {device ? (
            <>
              <Button type="button" variant="outline" onClick={() => cancelLogin(device.loginId)} disabled={busy}>
                {action === "canceling" ? "正在取消…" : "取消登录"}
              </Button>
              <Button
                nativeButton={false}
                render={<a href={device.verificationUrl} target="_blank" rel="noopener noreferrer" />}
                disabled={busy}
              >
                前往授权
                <ExternalLink />
              </Button>
            </>
          ) : (
            <>
              <Button type="button" variant="outline" onClick={refresh} disabled={busy}>
                <RefreshCw />
                重新检测
              </Button>
              {discovery?.status === "login_required" && (
                <Button type="button" onClick={startLogin} disabled={busy}>
                  {action === "starting" ? <Loader2 className="animate-spin motion-reduce:animate-none" /> : <LogIn />}
                  {action === "starting" ? "正在获取设备码…" : "登录 Codex"}
                </Button>
              )}
              {disabled && (
                <Button nativeButton={false} render={<Link href="/settings/general#local-agent" />}>
                  前往通用设置
                </Button>
              )}
              {configuredId !== undefined && !disabled && discovery?.status !== "login_required" && (
                <Button type="button" onClick={() => onLocate(configuredId)} disabled={busy}>查看配置</Button>
              )}
              {ready && configuredId === undefined && (
                <Button type="button" onClick={() => addCodex(onAdded)} disabled={busy}>
                  {action === "adding" && <Loader2 className="animate-spin motion-reduce:animate-none" />}
                  {action === "adding" ? "正在添加…" : "添加到模型"}
                </Button>
              )}
            </>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
