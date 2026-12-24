"use client";

import { Download } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogClose,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { DialogContent } from "@/components/shared/dialog-content";

interface ExportConfigDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onExport: () => void;
}

export function ExportConfigDialog({
  open,
  onOpenChange,
  onExport,
}: ExportConfigDialogProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>导出配置</DialogTitle>
          <DialogDescription>导出当前全部 API 配置和模型为 JSON 文件，不包含密钥与代理密码。</DialogDescription>
        </DialogHeader>

        <DialogFooter>
          <DialogClose render={<Button variant="outline" />}>取消</DialogClose>
          <Button onClick={onExport}>
            <Download />
            导出 JSON
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
