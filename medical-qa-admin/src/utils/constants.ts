/** 与后端 ResultCode / 状态机保持一致的常量与展示映射。 */
import type { CategoryNode, CategoryOption } from '@/types/models'

export interface StatusMeta {
  label: string
  type: 'info' | 'success' | 'warning' | 'danger' | string
}

export const ERROR_CODE_TEXT: Record<number, string> = {
  400: '请求参数错误',
  401: '未登录或登录已过期',
  403: '当前角色无操作权限',
  404: '资源不存在',
  405: '请求方式不支持',
  500: '服务端内部错误',
  1001: '参数校验失败',
  1002: '业务处理失败',
  2001: '安全拒答',
  2002: '资料不足',
  3001: '不支持的文件类型',
  3002: '文件超过大小限制',
  3003: '知识文档不存在',
  3004: '文档解析失败',
  3005: '非法状态流转',
  3006: '审核未通过，禁止发布',
  3007: '已发布文档禁止该操作，请先下线',
  3008: '版本不存在或回滚失败',
  3009: '切片参数非法',
  3010: '分类存在子分类或已关联文档',
  3011: '文件重复（相同文件内容已存在）',
  3012: '解析任务不存在',
  3013: '切片不存在',
  3014: '标签已被引用',
  4004: '会话不存在',
  4010: '文件存储不可用',
  3101: 'Embedding 向量维度与 vector(1536) 不一致',
  3102: 'Embedding 供应商不可用',
  3103: '向量化回填任务正在执行，请稍后重试',
  5001: '模型供应商不可用'
}

export const CATEGORY_TYPES: Array<{ value: string; label: string }> = [
  { value: 'DISEASE', label: '疾病' },
  { value: 'DRUG', label: '药品' },
  { value: 'EXAMINATION', label: '检查' },
  { value: 'ARTICLE', label: '科普文章' }
]

export const ALLOWED_FILE_TYPES: string[] = ['pdf', 'doc', 'docx', 'txt', 'html', 'htm', 'xls', 'xlsx']
export const MAX_FILE_SIZE_MB = 50

export const PARSE_STATUS: Record<string, StatusMeta> = {
  NONE: { label: '未解析', type: 'info' },
  PENDING: { label: '等待解析', type: 'info' },
  PARSING: { label: '解析中', type: 'warning' },
  PARSED: { label: '已解析', type: 'success' },
  FAILED: { label: '解析失败', type: 'danger' }
}

export const REVIEW_STATUS: Record<string, StatusMeta> = {
  PENDING: { label: '待审核', type: 'warning' },
  APPROVED: { label: '审核通过', type: 'success' },
  REJECTED: { label: '审核驳回', type: 'danger' }
}

export const DOC_STATUS: Record<string, StatusMeta> = {
  DRAFT: { label: '草稿', type: 'info' },
  PUBLISHED: { label: '已发布', type: 'success' },
  OFFLINE: { label: '已下线', type: 'warning' }
}

export const TASK_STATUS: Record<string, StatusMeta> = {
  PENDING: { label: '等待中', type: 'info' },
  PARSING: { label: '解析中', type: 'warning' },
  PARSED: { label: '已完成', type: 'success' },
  FAILED: { label: '失败', type: 'danger' }
}

export const CHUNK_STATUS: Record<string, StatusMeta> = {
  ENABLED: { label: '启用', type: 'success' },
  DISABLED: { label: '停用', type: 'info' }
}

/** 通用启停状态（用户 / 小程序用户 / 分类 / 切片共用，与后端 EnableStatusEnum 对应） */
export const ENABLE_STATUS: Record<string, StatusMeta> = {
  ENABLED: { label: '启用', type: 'success' },
  DISABLED: { label: '停用', type: 'info' }
}

export const ENABLE_OPTIONS: Array<{ value: 'ENABLED' | 'DISABLED'; label: string }> = [
  { value: 'ENABLED', label: '启用' },
  { value: 'DISABLED', label: '停用' }
]

/** 角色标签颜色（与后端 RoleCodeEnum 对应） */
export const ROLE_TAG_TYPE: Record<string, 'danger' | 'warning' | 'success' | 'info' | 'primary'> = {
  ADMIN: 'danger',
  REVIEWER: 'warning',
  AI_REVIEWER: 'success',
  USER: 'info'
}

export const EMBEDDING_STATUS: Record<string, StatusMeta> = {
  NOT_INDEXED: { label: '未向量化', type: 'info' },
  INDEXED: { label: '已向量化', type: 'success' },
  FAILED: { label: '失败', type: 'danger' }
}

export const PARSE_STAGES: string[] = [
  'UPLOADED', 'TYPE_CHECK', 'PARSE', 'CLEAN', 'EXTRACT', 'CHUNK', 'DONE'
]
export const PARSE_STAGE_TEXT: Record<string, string> = {
  UPLOADED: '已上传',
  TYPE_CHECK: '类型与安全检查',
  PARSE: '文档解析',
  CLEAN: '内容清洗',
  EXTRACT: '结构化提取',
  CHUNK: '知识切片',
  DONE: '完成'
}

const FALLBACK: StatusMeta = { label: '未知', type: 'info' }

const STATUS_MAPS: Record<string, Record<string, StatusMeta>> = {
  parse: PARSE_STATUS,
  review: REVIEW_STATUS,
  doc: DOC_STATUS,
  task: TASK_STATUS,
  chunk: CHUNK_STATUS,
  enable: ENABLE_STATUS,
  embedding: EMBEDDING_STATUS
}

export function statusMeta(group: string, value?: string | null): StatusMeta {
  if (!value) return FALLBACK
  const map = STATUS_MAPS[group]
  return (map && map[value]) || { label: value, type: 'info' }
}

export function categoryTypeLabel(value?: string | null): string {
  return CATEGORY_TYPES.find((item) => item.value === value)?.label || value || '-'
}

/** 展开分类树为一维数组，供下拉框使用（带层级前缀）。 */
export function flattenCategoryTree(
  tree?: CategoryNode[] | null,
  depth = 0,
  result: CategoryOption[] = []
): CategoryOption[] {
  ;(tree || []).forEach((node) => {
    result.push({
      ...node,
      depth,
      label: `${'　'.repeat(depth)}${depth ? '└ ' : ''}${node.categoryName}`
    })
    if (node.children?.length) flattenCategoryTree(node.children, depth + 1, result)
  })
  return result
}
