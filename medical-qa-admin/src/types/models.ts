/**
 * 管理端常用接口模型（与后端 VO 字段保持一致）。
 * 采用索引签名保留后端扩展字段，核心字段仍具类型约束。
 */
export interface PageResult<T = Record<string, any>> {
  records: T[]
  total: number
  pageNum: number
  pageSize: number
  pages?: number
}

export interface TagVO {
  id: string | number
  tagName?: string
  name?: string
  status?: string
  documentCount?: number
  [key: string]: any
}

export interface TagHotVO {
  tagId: string | number
  tagName: string
  tagCode?: string
  refCount: number
}

export interface TagStatsVO {
  totalTags: number
  autoTags: number
  manualTags: number
  orphanAutoTags: number
  taggedDocuments: number
  totalRelations: number
  maxTagsPerDocument: number
  maxDocumentTags: number
  capacityLevel: 'NORMAL' | 'WARNING' | 'CRITICAL'
  alerts: string[]
  hotTags: TagHotVO[]
  generatedAt?: string
}

export interface CategoryNode {
  id: string | number
  parentId?: string | number | null
  categoryName: string
  categoryType?: string
  categoryCode?: string
  code?: string
  description?: string
  status?: string
  sortOrder?: number
  documentCount?: number
  children?: CategoryNode[]
  [key: string]: any
}

export interface CategoryOption extends CategoryNode {
  depth: number
  label: string
}

export interface DocumentVO {
  id: string | number
  title?: string
  categoryId?: string | number | null
  categoryName?: string
  tags?: TagVO[]
  status?: string
  reviewStatus?: string
  parseStatus?: string
  version?: string | number
  chunkCount?: number
  fileSize?: number
  fileName?: string
  fileType?: string
  source?: string
  publisher?: string
  sourceUrl?: string
  publishDate?: string
  effectiveDate?: string
  expireDate?: string
  reviewBy?: string
  reviewTime?: string
  createdBy?: string
  createTime?: string
  updateTime?: string
  contentPreview?: string
  parseError?: string
  [key: string]: any
}

export interface ChunkVO {
  id: string | number
  documentId?: string | number
  chunkTitle?: string
  title?: string
  content?: string
  status?: string
  embeddingStatus?: string
  tokenCount?: number
  chunkIndex?: number
  [key: string]: any
}

export interface ParseTaskVO {
  id: string | number
  documentId?: string | number
  status?: string
  stage?: string
  progress?: number
  errorMessage?: string
  chunkCount?: number
  [key: string]: any
}

export interface DashboardOverview {
  documentTotal?: number
  publishedDocuments?: number
  pendingReview?: number
  chunkTotal?: number
  categoryCount?: number
  tagCount?: number
  vectorizedChunks?: number
  vectorizationRate?: number
  recentAuditLogs?: AuditLogVO[]
  [key: string]: any
}

export interface AuditLogVO {
  id?: string | number
  operator?: string
  operation?: string
  targetType?: string
  targetId?: string | number
  detail?: string
  createTime?: string
  [key: string]: any
}

export interface SearchGapWordVO {
  keyword: string
  count: number
  firstSeen?: string
  lastSeen?: string
  sources?: string[]
}

export interface SearchGapVO {
  days: number
  totalSearches: number
  zeroHitSearches: number
  lowHitSearches: number
  zeroHitWords: SearchGapWordVO[]
  lowHitWords: SearchGapWordVO[]
}

export interface TokenCountVO {
  textLength: number
  characters: number
  cjkCharacters: number
  otherCharacters: number
  estimatedTokens: number
  model?: string | null
  rule?: string
  [key: string]: any
}

export interface TokenUsageDaily {
  date: string
  promptTokens: number
  completionTokens: number
  totalTokens: number
  qaCount: number
}

export interface TokenUsageVO {
  days: number
  startDate: string
  endDate: string
  estimated: boolean
  rule: string
  realTokenCount?: number
  estimatedTokenCount?: number
  promptTokens: number
  completionTokens: number
  totalTokens: number
  qaCount: number
  sessionCount: number
  daily: TokenUsageDaily[]
  [key: string]: any
}

export interface PublicSearchItem {
  id: string | number
  documentId?: string | number
  title?: string
  chunkTitle?: string
  content?: string
  snippet?: string
  publisher?: string
  publishDate?: string
  categoryName?: string
  [key: string]: any
}

/** 管理端用户（RBAC，不返回 password_hash） */
export interface SysUserVO {
  id: string | number
  username?: string
  nickname?: string
  roleId?: string | number
  roleCode?: string
  roleName?: string
  status?: string
  lastLoginTime?: string
  createTime?: string
  updateTime?: string
  [key: string]: any
}

/** 管理端角色（含已分配权限与用户数） */
export interface SysRoleVO {
  id: string | number
  roleCode?: string
  roleName?: string
  description?: string
  builtin?: boolean
  userCount?: number
  permissionIds?: Array<string | number>
  permissionCodes?: string[]
  createTime?: string
  updateTime?: string
  [key: string]: any
}

/** 管理端权限点 */
export interface SysPermissionVO {
  id: string | number
  permCode?: string
  permName?: string
  module?: string
  permType?: string
  resource?: string
  httpMethod?: string
  description?: string
  sortOrder?: number
  [key: string]: any
}

/** 小程序用户（C 端，微信登录产生） */
export interface MiniUserVO {
  id: string | number
  openid?: string
  unionid?: string
  nickname?: string
  avatarUrl?: string
  /** 0 未知 / 1 男 / 2 女 */
  gender?: number
  province?: string
  city?: string
  phone?: string
  /** mp-weixin / h5 */
  platform?: string
  /** ENABLED / DISABLED */
  status?: string
  loginCount?: number
  lastLoginTime?: string
  createTime?: string
  updateTime?: string
  [key: string]: any
}
