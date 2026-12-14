"use client";

import { useEffect, useState } from "react";

type QueryResult<T> =
  | { status: "loading" | "failed"; data?: never }
  | { status: "ready"; data: T };

/** 每个区块独立返回，慢请求或错误不会阻塞其他区块。 */
export function useDashboardQuery<T>(load: () => Promise<T>) {
  const [result, setResult] = useState<QueryResult<T>>({ status: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    load().then(
      (data) => {
        if (active) {
          setResult({ status: "ready", data });
        }
      },
      () => {
        if (active) {
          setResult({ status: "failed" });
        }
      },
    );
    return () => {
      active = false;
    };
  }, [load, attempt]);

  const retry = () => {
    setResult({ status: "loading" });
    setAttempt((value) => value + 1);
  };

  return { ...result, retry };
}
