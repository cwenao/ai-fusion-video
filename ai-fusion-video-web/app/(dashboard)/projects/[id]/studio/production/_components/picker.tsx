import {
  Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue,
} from "@/components/ui/select"

export function Picker({ label, options, value, change, disabled }: {
  label: string
  options: { value: string; label: string }[]
  value: string
  change: (value: string) => void
  disabled?: boolean
}) {
  return (
    <Select items={options} value={value || null} disabled={disabled || options.length === 0}
      onValueChange={option => {
        if (option !== null) {
          change(option)
        }
      }}>
      <SelectTrigger className="w-full min-w-0" aria-label={label}>
        <SelectValue placeholder={options.length ? label : "暂无可选项"} />
      </SelectTrigger>
      <SelectContent>
        <SelectGroup>
          {options.map(item => <SelectItem value={item.value} key={item.value}>{item.label}</SelectItem>)}
        </SelectGroup>
      </SelectContent>
    </Select>
  )
}
