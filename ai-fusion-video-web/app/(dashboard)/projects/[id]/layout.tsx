"use client";

import { Loader2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { useProject } from "./project-context";

export default function ProjectDetailLayout({ children }: { children: React.ReactNode }) {
  const { project, loading, refresh } = useProject();

  if (loading) {
    return (
      <div className="flex items-center justify-center py-20">
        <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
      </div>
    );
  }
  if (!project) {
    return (
      <div role="status" className="flex items-center justify-center gap-2 py-20">
        项目加载失败
        <Button variant="outline" onClick={refresh}>重试</Button>
      </div>
    );
  }
  return children;
}
