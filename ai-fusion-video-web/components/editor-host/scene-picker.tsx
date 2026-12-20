"use client"

import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

export function ScenePicker({ label, value, items, select }: {
  label: string; value: number; items: { value: number; label: string }[]; select: (index: number) => void
}) {
  return (
    <label className="flex min-w-0 flex-col gap-2 text-sm">
      {label}
      <Select value={value} items={items} onValueChange={item => {
        if (item !== null) {
          select(item)
        }
      }}>
        <SelectTrigger className="w-full min-w-0" aria-label={label}>
          <SelectValue placeholder={label} />
        </SelectTrigger>
        <SelectContent>
          <SelectGroup>
            {items.map(item => <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>)}
          </SelectGroup>
        </SelectContent>
      </Select>
    </label>
  )
}
