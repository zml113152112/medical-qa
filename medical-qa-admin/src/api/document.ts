import { get, post, put, del, upload } from '@/utils/request'
import type { DocumentVO, PageResult } from '@/types/models'

const BASE = '/knowledge/document'

export type UploadForm = Record<string, unknown>

/** 把上传表单对象转成 FormData（tagIds 支持数组或逗号分隔字符串）。 */
function buildUploadForm(form: UploadForm | undefined, file: File | Blob, fieldName = 'file'): FormData {
  const fd = new FormData()
  fd.append(fieldName, file)
  Object.entries(form || {}).forEach(([key, value]) => {
    if (value === '' || value === null || value === undefined) return
    fd.append(key, Array.isArray(value) ? value.join(',') : String(value))
  })
  return fd
}

export const documentApi = {
  // 1. 上传文档（multipart）
  upload: (file: File, form?: UploadForm) => upload<DocumentVO>(`${BASE}/upload`, buildUploadForm(form, file)),
  // 2. 文档分页
  page: (params: Record<string, unknown>) =>
    get<PageResult<DocumentVO>>(`${BASE}/page`, params),
  // 3. 文档详情
  detail: (id: string | number) => get<DocumentVO>(`${BASE}/${id}`),
  // 4. 修改元数据（生成新版本）
  update: (id: string | number, data: Record<string, unknown>) => put<DocumentVO>(`${BASE}/${id}`, data),
  // 5. 删除（级联清理切片与向量行）
  delete: (id: string | number) => del<void>(`${BASE}/${id}`),
  // 6. 审核文档
  review: (id: string | number, data: Record<string, unknown>) => post<DocumentVO>(`${BASE}/${id}/review`, data),
  // 7. 发布
  publish: (id: string | number, data: Record<string, unknown> = {}) =>
    post<DocumentVO>(`${BASE}/${id}/publish`, data),
  // 8. 下线
  offline: (id: string | number, data: Record<string, unknown> = {}) =>
    post<DocumentVO>(`${BASE}/${id}/offline`, data),
  // 9. 替换文件
  replaceFile: (id: string | number, file: File, changeNote?: string) =>
    upload<DocumentVO>(`${BASE}/${id}/file`, buildUploadForm({ changeNote }, file)),
  // 10. 版本列表
  versions: (id: string | number) => get<Record<string, unknown>[]>(`${BASE}/${id}/versions`),
  // 11. 版本回滚
  rollback: (id: string | number, versionNo: string | number, data: Record<string, unknown> = {}) =>
    post<DocumentVO>(`${BASE}/${id}/version/${versionNo}/rollback`, data),
  // 29. 设置文档标签
  setTags: (id: string | number, tagIds: Array<string | number>) =>
    put<void>(`${BASE}/${id}/tags`, { tagIds })
}
