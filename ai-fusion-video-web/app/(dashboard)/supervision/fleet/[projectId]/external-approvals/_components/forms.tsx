import { useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { externalApi, type Configuration, type Binding } from "@/lib/api/supervision-fleet";
import { toastApiError } from "@/lib/api/toast-api-error";

interface Props {
  data: Configuration;
  project: number;
  reload: () => Promise<void>;
}

export function ChannelForm({ data, project, reload }: Props) {
  const [busy, setBusy] = useState(false);
  const [url, setUrl] = useState(data.targetUrl ?? "");
  const [secret, setSecret] = useState("");
  const [enabled, setEnabled] = useState(data.enabled);
  const [result, setResult] = useState("");
  const api = externalApi(project);
  async function submit(action: "probe" | "clear" | "save") {
    if (action === "clear" && !window.confirm("清空密钥和地址后将停止投递，确认清空？")) {
      return;
    }
    setBusy(true);
    setResult("");
    try {
      if (action === "probe") {
        setResult(await api.probe() ? "连接成功" : "连接失败，请检查地址和接收端");
        return;
      }
      if (action === "clear") {
        await api.clear();
      } else {
        await api.save(url, enabled, secret || undefined);
      }
      setSecret("");
      await reload();
      toast.success(action === "clear" ? "渠道已清空" : "渠道已保存");
    } catch (error) {
      toastApiError(error, "渠道操作失败");
    } finally {
      setBusy(false);
    }
  }
  return <form className="flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card p-4"
    onSubmit={event => {
      event.preventDefault();
      void submit("save");
    }}>
    <h2 className="text-lg font-semibold">Orca 通知</h2>
    <label className="flex min-w-0 flex-col gap-2">通知地址
      <Input type="url" required maxLength={1024} value={url} disabled={busy} onChange={event => setUrl(event.target.value)} />
    </label>
    <label className="flex min-w-0 flex-col gap-2">签名密钥 · {data.secretConfigured ? "已配置" : "未配置"}
      <Input type="password" autoComplete="new-password" minLength={32} maxLength={320} required={!data.secretConfigured}
        placeholder={data.secretConfigured ? "留空保留，输入新密钥覆盖" : "至少 32 个字符"}
        value={secret} disabled={busy} onChange={event => setSecret(event.target.value)} />
    </label>
    <label className="flex items-center gap-2"><input type="checkbox" checked={enabled} disabled={busy}
      onChange={event => setEnabled(event.target.checked)} />启用通知</label>
    <div className="flex flex-wrap items-center gap-2">
      <Button type="submit" disabled={busy}>保存渠道</Button>
      <Button type="button" variant="outline" disabled={busy || !data.secretConfigured || url !== data.targetUrl || !!secret}
        onClick={() => submit("probe")}>测试连接</Button>
      {data.secretConfigured && <Button type="button" variant="destructive-ghost" disabled={busy}
        onClick={() => submit("clear")}>清空渠道</Button>}
    </div>
    {result && <p role="status">{result}</p>}
  </form>;
}

export function Bindings({ data, project, reload }: Props) {
  const [busy, setBusy] = useState(false);
  async function save(binding: Binding) {
    setBusy(true);
    try {
      await externalApi(project).bind(binding);
      await reload();
      toast.success("身份绑定已更新");
    } catch (error) {
      toastApiError(error, "请核对审批人及项目权限");
    } finally {
      setBusy(false);
    }
  }
  return <section className="flex min-w-0 flex-col gap-4 p-1">
    <h2 className="text-lg font-semibold">项目审批人</h2>
    <form className="flex min-w-0 flex-wrap items-end gap-2" onSubmit={event => {
      event.preventDefault();
      const values = new FormData(event.currentTarget);
      void save({ roleCode: values.has("compliance") ? "COMPLIANCE" : "MANAGER",
        externalId: String(values.get("externalId")), userId: Number(values.get("userId")), enabled: true });
    }}>
      <label className="flex min-w-0 flex-col gap-2">外部身份
        <Input name="externalId" required maxLength={128} disabled={busy} />
      </label>
      <label className="flex min-w-0 flex-col gap-2">审批人编号
        <Input name="userId" type="number" required min={1} disabled={busy} />
      </label>
      <label className="flex h-9 items-center gap-2">
        <input name="compliance" type="checkbox" disabled={busy} />仅合规复核
      </label>
      <Button type="submit" variant="outline" disabled={busy}>绑定审批人</Button>
    </form>
    {data.bindings.map(row => <div key={row.externalId} className="flex flex-wrap items-center gap-2 break-all">
      <span>{row.externalId} · {row.roleCode === "COMPLIANCE" ? "合规复核" : "项目管理"} #{row.userId} · {row.enabled ? "已启用" : "已停用"}</span>
      <Button variant="ghost" disabled={busy} onClick={() => save({ ...row, enabled: !row.enabled })}>
        {row.enabled ? "停用" : "启用"}
      </Button>
    </div>)}
  </section>;
}
