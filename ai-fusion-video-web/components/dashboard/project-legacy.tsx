"use client";

import { useState, type ReactNode } from "react";
import { ChevronDown, SlidersHorizontal } from "lucide-react";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";

export function Advanced({
  children,
  label = "高级 / 兼容旧版",
  collapsed = false,
}: {
  children: ReactNode;
  label?: string;
  collapsed?: boolean;
}) {
  const [open, setOpen] = useState(false);
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <Button
        type="button"
        aria-label={label}
        title={label}
        aria-expanded={open}
        variant="ghost"
        size={collapsed ? "icon" : "default"}
        className={collapsed ? "self-center" : "justify-start"}
        onClick={() => setOpen(!open)}
      >
        <SlidersHorizontal />
        {!collapsed && (
          <>
            {label}
            <ChevronDown className={cn("ml-auto", open && "rotate-180")} />
          </>
        )}
      </Button>
      {open && <div className="flex min-w-0 flex-col gap-2 p-1">{children}</div>}
    </div>
  );
}
