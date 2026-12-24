import { Button } from "@/components/ui/button";
import { storedCredentialHint } from "@/lib/settings/form-validation";

interface StoredCredentialProps {
  configured?: boolean;
  clear?: boolean;
  onClear?: (clear: boolean) => void;
  disabled?: boolean;
}

export function StoredCredential({ configured, clear, onClear, disabled }: StoredCredentialProps) {
  if (!configured) {
    return null;
  }
  return (
    <div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
      <span>{storedCredentialHint(configured, !!clear)}</span>
      {onClear && (
        <Button
          type="button"
          size="xs"
          variant={clear ? "outline" : "destructive-ghost"}
          disabled={disabled}
          onClick={() => onClear(!clear)}
        >
          {clear ? "撤销清空" : "清空"}
        </Button>
      )}
    </div>
  );
}
