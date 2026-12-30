import { onMounted, reactive, ref, type Ref } from 'vue'
import type { PageResult } from '@/types/models'

/** 分页查询参数基础结构（各页面在此之上追加筛选项） */
export type PagedQuery = Record<string, any> & {
  pageNum: number
  pageSize: number
}

export interface UsePagedListOptions<T, Q extends PagedQuery> {
  /** 分页请求（如 xxxApi.page） */
  fetcher: (params: Record<string, any>) => Promise<PageResult<T>>
  /** 初始/重置使用的查询条件（pageNum/pageSize + 筛选项） */
  initialQuery: Q
  /** 将响应式查询条件加工为请求参数（如附加日期范围、固定过滤条件） */
  buildParams?: (query: Q) => Record<string, any>
  /** 挂载后自动加载，默认 true */
  immediate?: boolean
  /** 重置时同步清理页面内额外筛选状态（如日期范围） */
  onReset?: () => void
}

/**
 * 分页列表通用逻辑：loading / rows / total / query / load / search / reset。
 * 不同页面通过入参 initialQuery、fetcher、buildParams、onReset 分配自己的数据源与筛选项。
 */
export function usePagedList<T, Q extends PagedQuery>(options: UsePagedListOptions<T, Q>) {
  const { fetcher, initialQuery, buildParams, immediate = true, onReset } = options
  const loading = ref(false)
  const rows = ref([]) as Ref<T[]>
  const total = ref(0)
  const query = reactive({ ...initialQuery }) as unknown as Q

  async function load(): Promise<void> {
    loading.value = true
    try {
      const payload = buildParams
        ? buildParams({ ...query } as Q)
        : { ...query }
      const data = await fetcher(payload)
      rows.value = data?.records || []
      total.value = Number(data?.total || 0)
    } finally {
      loading.value = false
    }
  }

  function search(): void {
    query.pageNum = 1
    load()
  }

  function reset(): void {
    Object.assign(query, initialQuery)
    onReset?.()
    load()
  }

  if (immediate) onMounted(load)

  return { loading, rows, total, query, load, search, reset }
}
