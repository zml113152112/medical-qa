import { get, post } from '@/utils/request'

const BASE = '/knowledge/vectorization'

export interface VectorizationStatus {
  provider?: string
  dimension?: number
  dbVectorType?: string
  totalChunks?: number
  indexedChunks?: number
  pendingChunks?: number
  coverageRate?: number
  [key: string]: unknown
}

export interface VectorSearchHit {
  chunkId?: string | number
  documentId?: string | number
  documentTitle?: string
  chunkTitle?: string
  contentPreview?: string
  sectionPath?: string
  sourcePage?: string
  publisher?: string
  version?: string
  lexicalScore?: number
  vectorScore?: number
  score?: number
  retriever?: string
  [key: string]: any
}

export type VectorSearchResult = VectorSearchHit[]

export const vectorizationApi = {
  // 第三阶段：回填状态与覆盖率（含 provider / dimension / dbVectorType 维度一致性核对）
  status: () => get<VectorizationStatus>(`${BASE}/status`),
  // 增量回填（force=true 时全量重算）
  backfill: (data: Record<string, any> = {}) => post<Record<string, any>>(`${BASE}/backfill`, data),
  // 全量强制重建（切换 Embedding 模型后）
  reindex: (data: Record<string, any> = {}) => post<Record<string, any>>(`${BASE}/reindex`, data),
  // 混合检索调试
  search: (question: string, topK = 5) =>
    get<VectorSearchResult>('/knowledge/rag/search', { question, topK })
}
