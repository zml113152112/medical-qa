/** 文本截断 */
export function truncate(text, max = 60) {
  if (!text) return ''
  return text.length > max ? `${text.slice(0, max)}…` : text
}

/** 从回答中分离正文与免责声明（后端已在 answer 末尾附加声明） */
export function splitAnswer(answer = '') {
  const marker = '\n\n'
  const idx = answer.lastIndexOf(marker)
  if (idx > 0) {
    return { body: answer.slice(0, idx), footer: answer.slice(idx + marker.length) }
  }
  return { body: answer, footer: '' }
}

/** 简单时间展示 */
export function shortTime(value) {
  if (!value) return ''
  return String(value).slice(5, 16)
}
