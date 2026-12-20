import type { ReactNode } from "react"

export default function StudioLayout({ children }: { children: ReactNode }) {
  return <div className="min-w-0 px-4 pt-2 md:px-6">{children}</div>
}
