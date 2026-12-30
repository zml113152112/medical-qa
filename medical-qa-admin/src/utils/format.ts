export function formatFileSize(bytes: number | string | null | undefined): string {
  const n = Number(bytes || 0)
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(2)} MB`
}

export function truncate(text: unknown, len = 80): string {
  const s = String(text ?? '')
  return s.length > len ? `${s.slice(0, len)}…` : s
}

export function formatJson(value: unknown): string {
  if (value === null || value === undefined) return '-'
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}

/** 千分位数字格式化（Token、数量等统计值展示） */
export function formatNumber(value: number | string | null | undefined): string {
  return Number(value || 0).toLocaleString('zh-CN')
}

/** 占比百分比（0~100，最大值保护），看板 / Token 统计等页面共用 */
export function percent(part: number | string | null | undefined, total: number | string | null | undefined): number {
  const t = Number(total || 0)
  if (!t) return 0
  return Math.min(100, Math.round((Number(part || 0) / t) * 100))
}

/** 后端时间统一 yyyy-MM-dd HH:mm:ss，直接展示；空值返回占位符。 */
export function displayTime(value?: string | null): string {
  return value || '-'
}

export function today(): string {
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

export function daysFromNow(days: number): string {
  const d = new Date()
  d.setDate(d.getDate() + days)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}
