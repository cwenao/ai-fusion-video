"use client";

import { useEffect, useMemo, useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { chargeApi, type Charge, type Review } from "@/lib/api/supervision-charges";
import type { BudgetStatus } from "@/lib/api/supervision";
import { useAuthStore } from "@/lib/store/auth-store";
import { canReconcile, chargeError, chargeStates, receipt, type Bill } from "@/lib/supervision-charges";

interface Props {
  projectId: number;
  manage: boolean;
  expanded?: boolean;
  reload: () => Promise<void>;
}

const outcomes: { value: Bill["terminalState"]; label: string }[] = [
  { value: "CHARGED", label: "已扣费" },
  { value: "FAILED_ZERO", label: "失败未扣费" },
  { value: "CANCELLED_ZERO", label: "取消未扣费" },
  { value: "REFUNDED", label: "已全额退款" },
];

const kinds: Record<string, string> = { IMAGE: "图像", VIDEO: "视频", AUDIO: "配音" };
const statusName = (status: string) => chargeStates.find(item => item.value === status)?.label ?? "未知状态";

function ReceiptForm({ api, order, saved }: {
  api: ReturnType<typeof chargeApi>;
  order: Charge;
  saved: (row: Charge) => void;
}) {
  const settled = order.status === "SETTLED";
  const [number, setNumber] = useState(order.externalBillingId ?? "");
  const [amount, setAmount] = useState(String(order.actualUnits ?? ""));
  const [evidence, setEvidence] = useState("");
  const [note, setNote] = useState("");
  const [terminal, setTerminal] = useState<Bill["terminalState"]>(order.terminalState ?? "CHARGED");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [message, setMessage] = useState("");
  const charged = terminal === "CHARGED";

  async function verify() {
    setBusy(true);
    setMessage("");
    setError("");
    try {
      const bill = await api.verify(order.submissionKey);
      setNumber(bill.externalBillingId);
      setAmount(String(bill.actualUnits));
      setTerminal(bill.terminalState);
      setMessage("已查到账单，请核对后提交");
    } catch (cause) {
      setError(chargeError(cause, "重查账单"));
    } finally {
      setBusy(false);
    }
  }

  async function submit() {
    setBusy(true);
    setMessage("");
    setError("");
    try {
      const data = receipt(number, amount, evidence, note, terminal);
      saved(await api.reconcile(order.submissionKey, data));
    } catch (cause) {
      setError(chargeError(cause, "核销"));
      setBusy(false);
    }
  }

  return (
    <form className="flex min-w-0 flex-col gap-3 p-1" onSubmit={event => {
      event.preventDefault();
      void submit();
    }}>
      <div className="grid min-w-0 gap-3 sm:grid-cols-2">
        <label className="flex min-w-0 flex-col gap-2">
          外部账单号
          <Input required maxLength={191} disabled={busy || settled} value={number} onChange={event => setNumber(event.target.value)} />
        </label>
        <div className="flex min-w-0 flex-col gap-2">
          账单结果
          <Select items={outcomes} disabled={busy || settled} value={terminal} onValueChange={value => {
            if (value) {
              setTerminal(value);
              setAmount(value === "CHARGED" ? "" : "0");
            }
          }}>
            <SelectTrigger className="w-full" aria-label="账单结果"><SelectValue placeholder="选择结果" /></SelectTrigger>
            <SelectContent>
              <SelectGroup>
                {outcomes.map(item => <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>)}
              </SelectGroup>
            </SelectContent>
          </Select>
        </div>
        <label className="flex min-w-0 flex-col gap-2">
          实扣单元
          <Input required inputMode="numeric" value={amount} disabled={busy || settled || !charged}
            aria-invalid={Boolean(error && !/^[1-9][0-9]*$/.test(amount) && charged)}
            onChange={event => setAmount(event.target.value)} />
        </label>
        <label className="flex min-w-0 flex-col gap-2">
          账单凭据
          <Input required maxLength={512} disabled={busy} value={evidence} onChange={event => setEvidence(event.target.value)} />
        </label>
        <label className="flex min-w-0 flex-col gap-2 sm:col-span-2">
          核销备注
          <Input required maxLength={512} disabled={busy} value={note} onChange={event => setNote(event.target.value)} />
        </label>
      </div>
      <p className="text-muted-foreground">
        {settled ? "补签仅记录凭据与备注，金额保持不变。" : charged ? "实扣将替换预占金额，核销后不可修改。" : "确认实扣为零后释放预占，核销后不可修改。"}
      </p>
      {error && <p role="alert" className="text-destructive">{error}</p>}
      {message && <p role="status">{message}</p>}
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" disabled={busy || settled} onClick={verify}>重查账单</Button>
        <Button disabled={busy} type="submit">{busy ? "处理中…" : settled ? "补签审计" : charged ? "实扣核销" : "释放预占"}</Button>
      </div>
    </form>
  );
}

export function ChargeReconciliationPanel(props: Props) {
  const [open, setOpen] = useState(Boolean(props.expanded));
  const roles = useAuthStore(state => state.user?.roles);
  if (!props.manage || !roles?.includes("admin")) {
    return <p className="text-sm text-muted-foreground">扣费核销仅限有项目管理权限的系统管理员操作。</p>;
  }
  return <div className="flex min-w-0 flex-col gap-3">
    <Button variant="outline" aria-expanded={open} onClick={() => setOpen(!open)}>
      {open ? "收起核销台" : "打开核销台"}
    </Button>
    {open && <ChargeDesk {...props} roles={roles} />}
  </div>;
}

function ChargeDesk({ projectId, reload, roles }: Props & { roles: string[] }) {
  const api = useMemo(() => chargeApi(projectId), [projectId]);
  const [status, setStatus] = useState("FROZEN_UNKNOWN_CHARGE");
  const [target, setTarget] = useState("");
  const [query, setQuery] = useState({ status, target, cursors: [] as number[] });
  const [rows, setRows] = useState<Charge[]>([]);
  const [budget, setBudget] = useState<BudgetStatus>();
  const [key, setKey] = useState("");
  const [detail, setDetail] = useState<Review>();
  const [error, setError] = useState("");
  const [detailError, setDetailError] = useState("");
  const [loading, setLoading] = useState(true);
  const [revision, setRevision] = useState(0);

  useEffect(() => {
    let active = true;
    Promise.all([api.list(query.status, query.target, query.cursors.at(-1)), api.budget()])
      .then(([orders, pool]) => {
        if (active) {
          setRows(orders);
          setBudget(pool);
        }
      })
      .catch(cause => {
        if (active) {
          setError(chargeError(cause, "读取订单"));
        }
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });
    return () => {
      active = false;
    };
  }, [api, query, revision]);

  useEffect(() => {
    if (!key) {
      return;
    }
    let active = true;
    api.review(key).then(value => {
      if (active) {
        setDetail(value);
      }
    }).catch(cause => {
      if (active) {
        setDetailError(chargeError(cause, "读取核销详情"));
      }
    });
    return () => {
      active = false;
    };
  }, [api, key, revision]);

  function select(value: string) {
    setDetail(undefined);
    setDetailError("");
    setKey(value);
  }

  function search(cursors: number[] = []) {
    select("");
    setLoading(true);
    setError("");
    setQuery(cursors.length ? { ...query, cursors } : { status, target, cursors });
  }

  function saved(row: Charge) {
    setDetail(undefined);
    setKey(row.submissionKey);
    setLoading(true);
    setError("");
    setRevision(value => value + 1);
    void reload().catch(() => setError("已核销，导演台同步失败，请刷新"));
  }

  const order = detail?.order;
  return (
    <section aria-label="扣费核销" className="flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card p-4 text-sm">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-base font-semibold">扣费核销</h2>
        {budget && <span>已用 {budget.consumedUnits} / {budget.maxComputeUnits} 单元</span>}
      </div>
      {budget && budget.consumedUnits > budget.maxComputeUnits && (
        <p role="alert" className="text-destructive">实扣超出预算，已暂停新订单。请核对账单或追加预算。</p>
      )}
      <form className="flex min-w-0 flex-wrap items-center gap-2 p-1" onSubmit={event => {
        event.preventDefault();
        search();
      }}>
        <Select items={chargeStates} value={status} onValueChange={value => {
          if (value) {
            setStatus(value);
          }
        }}>
          <SelectTrigger aria-label="订单状态"><SelectValue placeholder="订单状态" /></SelectTrigger>
          <SelectContent>
            <SelectGroup>
              {chargeStates.map(item => <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>)}
            </SelectGroup>
          </SelectContent>
        </Select>
        <Input className="min-w-0 grow basis-48" placeholder="目标标识" aria-label="目标标识" value={target}
          onChange={event => setTarget(event.target.value)} />
        <Button type="submit" variant="outline" disabled={loading}>查询</Button>
      </form>
      {loading ? <p role="status">正在查询订单…</p> : error ? <p role="alert" className="text-destructive">{error}</p>
        : rows.length === 0 ? <p className="text-muted-foreground">没有符合条件的订单</p> : (
          <ul className="min-w-0 divide-y divide-border/20">
            {rows.map(row => (
              <li key={row.id} className="flex flex-wrap items-center gap-3 py-3">
                <div className="min-w-0 grow basis-48 break-all">
                  <p>{kinds[row.modality] ?? "生成"} · {row.targetKey}</p>
                  <p className="text-xs text-muted-foreground">{row.submissionKey}</p>
                </div>
                <span>{statusName(row.status)}</span>
                <span>预占 {row.quoteUpperBound} · 实扣 {row.actualUnits ?? "—"}</span>
                <Button variant="outline" aria-pressed={key === row.submissionKey}
                  onClick={() => select(key === row.submissionKey ? "" : row.submissionKey)}>
                  {key === row.submissionKey ? "收起" : "详情"}
                </Button>
              </li>
            ))}
          </ul>
        )}
      {(query.cursors.length > 0 || rows.length === 100) && (
        <div className="flex gap-2">
          <Button variant="outline" disabled={loading || !query.cursors.length}
            onClick={() => search(query.cursors.slice(0, -1))}>上一页</Button>
          <Button variant="outline" disabled={loading || rows.length < 100}
            onClick={() => search([...query.cursors, rows[rows.length - 1].id])}>下一页</Button>
        </div>
      )}
      {detailError && <p role="alert" className="text-destructive">{detailError}</p>}
      {key && !detail && !detailError && <p role="status">正在读取核销详情…</p>}
      {detail && order && (
        <div className="flex min-w-0 flex-col gap-3 break-all rounded-lg border border-border/20 bg-background/70 p-3">
          <h3 className="font-semibold">{statusName(order.status)} · {order.submissionKey}</h3>
          <p>{order.providerCode ?? "—"} · {order.specKey ?? "—"} · 权威单价 {detail.price?.effectiveUnitPrice ?? "—"}
            {" "}· 样本 {detail.price?.sampleCount ?? "—"}</p>
          {canReconcile(roles, order.status, order.reviewedBy) && <ReceiptForm key={key} api={api} order={order} saved={saved} />}
          {order.status === "SETTLED" && (
            <p role="status">账单 {order.externalBillingId} · 实扣 {order.actualUnits} 单元</p>
          )}
          {detail.audits.map(audit => (
            <p key={audit.id}>管理员 #{audit.actorId} · {audit.createdAt} · {audit.evidence ?? "—"} · {audit.note ?? "—"}</p>
          ))}
        </div>
      )}
    </section>
  );
}
