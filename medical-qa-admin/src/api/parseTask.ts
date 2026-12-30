import { get, post } from '@/utils/request'
import type { PageResult, ParseTaskVO } from '@/types/models'

const BASE = '/knowledge/parse'

export const parseTaskApi = {
  // 16. 任务状态（前端轮询）
  get: (id: string | number) => get<ParseTaskVO>(`${BASE}/task/${id}`),
  // 17. 任务列表
  list: (params: Record<string, unknown> = {}) => get<PageResult<ParseTaskVO>>(`${BASE}/tasks`, params),
  // 18. 失败重试
  retry: (id: string | number) => post<ParseTaskVO>(`${BASE}/task/${id}/retry`)
}

export interface PollParseTaskOptions {
  onProgress?: (task: ParseTaskVO) => void
  interval?: number
  maxTimes?: number
}

/** 轮询解析任务到终态；onProgress 用于展示 stage / progress。 */
export function pollParseTask(
  taskId: string | number,
  { onProgress, interval = 1200, maxTimes = 60 }: PollParseTaskOptions = {}
): Promise<ParseTaskVO> {
  return new Promise((resolve, reject) => {
    let times = 0
    const timer = setInterval(async () => {
      times += 1
      try {
        const task = await parseTaskApi.get(taskId)
        if (onProgress) onProgress(task)
        if (task.status === 'PARSED' || task.status === 'FAILED' || times >= maxTimes) {
          clearInterval(timer)
          resolve(task)
        }
      } catch (e) {
        clearInterval(timer)
        reject(e)
      }
    }, interval)
  })
}
