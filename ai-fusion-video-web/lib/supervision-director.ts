import type { Card, DecisionLink, Group, SignResult, Snapshot } from "./api/supervision-director";

export const tasks = { progress: "看进度", decide: "做决定", review: "验成片" };
export type Task = keyof typeof tasks;

export function initialTask(data: Snapshot, query: URLSearchParams): Task {
  if (query.has("compareTarget") && selectedItem(data.cards, query)?.sessionId) {
    return "review";
  }
  const task = query.get("task");
  if (task === "progress" || task === "decide" || task === "review") {
    return task;
  }
  if (query.has("sessionId")) {
    return "review";
  }
  if (data.cards.length || query.has("decisionId")) {
    return "decide";
  }
  const triage = data.review?.triage;
  return data.review?.groups.length || triage?.red || triage?.amber || (triage?.green && !triage.greenSigned)
    ? "review" : "progress";
}

export function matchLink(query: URLSearchParams, item: DecisionLink, group: string) {
  const fields = { group, targetKind: item.targetKind, targetId: item.targetId,
    targetVersion: item.targetVersion, decisionId: item.decisionId, sessionId: item.sessionId };
  const keys = Object.entries(fields).filter(([key]) => query.has(key));
  return keys.length > 0 && keys.every(([key, value]) => value != null && String(value) === query.get(key));
}

export function selectedItem(cards: Card[], query: URLSearchParams) {
  return cards.flatMap(card => card.items.filter(item => matchLink(query, item, card.causeGroupKey)))[0];
}

export function mergeResults(previous: SignResult[], incoming: SignResult[]) {
  const results = new Map(previous.map(row => [row.groupKey, row]));
  for (const row of incoming) {
    results.set(row.groupKey, row);
  }
  return [...results.values()];
}

export function currentGroups(groups: Group[], results: SignResult[]) {
  return groups.filter(group => !results.some(r => r.status === "SIGNED" && r.groupKey === group.groupKey
    && r.shots.every(s => group.shots.some(t => t.targetId === s.targetId && t.dependencyDigest === s.dependencyDigest))));
}

export function align(players: HTMLMediaElement[], time: number, tolerance = 0) {
  for (const player of players) {
    if (Math.abs(player.currentTime - time) > tolerance) {
      player.currentTime = time;
    }
  }
}

export function listen(players: HTMLMediaElement[], index: number) {
  for (const player of players) {
    player.muted = true;
  }
  if (index >= 0) {
    players[index].muted = false;
  }
}

export function reconnectDelay(attempt: number) {
  return Math.min(30000, 1000 * 2 ** attempt);
}

export function readEvents(buffer: string, cursor: string) {
  const frames = buffer.split(/\r?\n\r?\n/);
  const rest = frames.pop()!;
  let next = cursor;
  let rebuild = false;
  for (const frame of frames) {
    const event = /^event: *(.*)$/m.exec(frame)?.[1];
    const id = /^id: *(\d+)$/m.exec(frame)?.[1];
    if (!id || BigInt(id) <= BigInt(next)) {
      continue;
    }
    if (event === "SNAPSHOT_REBUILD_REQUIRED") {
      const rebuilt = /"rebuiltCursorId"\s*:\s*"?(\d+)"?\s*[,}]/.exec(frame)?.[1];
      if (rebuilt !== id) {
        throw new Error("快照游标不一致");
      }
      next = rebuilt;
      rebuild = true;
    } else {
      next = id;
    }
  }
  return { rest, next, rebuild };
}

export async function consumeEvents(body: ReadableStream<Uint8Array>, cursor: string,
  commit: (next: string, rebuild: boolean) => Promise<void>) {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  try {
    while (true) {
      const chunk = await reader.read();
      if (chunk.done) {
        break;
      }
      const parsed = readEvents(buffer + decoder.decode(chunk.value, { stream: true }), cursor);
      buffer = parsed.rest;
      if (parsed.next !== cursor) {
        await commit(parsed.next, parsed.rebuild);
        cursor = parsed.next;
      }
    }
  } finally {
    await reader.cancel();
  }
}

export function projectCursor(storage: Pick<Storage, "getItem" | "setItem">, project: number) {
  const key = "supervision:cursor:" + project;
  return {
    read() {
      const saved = storage.getItem(key);
      return saved && /^\d+$/.test(saved) ? saved : "0";
    },
    commit(next: string) {
      storage.setItem(key, next);
    },
  };
}
