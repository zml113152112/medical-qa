import { get, post } from '@/utils/request'
import type { TokenCountVO, TokenUsageVO } from '@/types/models'

export const tokenApi = {
  /** 计算文本 Token（估算） */
  count: (text: string, model?: string) => post<TokenCountVO>('/system/token/count', { text, model }),
  /** 查询最近 N 天 AI 问答 Token 消耗（按日） */
  usage: (days = 7) => get<TokenUsageVO>('/system/token/usage', { days })
}
