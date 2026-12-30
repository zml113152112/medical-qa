import { ElMessageBox } from 'element-plus'

export interface ConfirmOptions {
  title?: string
  confirmText?: string
  /** 是否使用危险（红色）确认按钮，默认 false */
  danger?: boolean
  type?: 'warning' | 'info' | 'success' | 'error'
}

/**
 * 统一二次确认：确认返回 true，取消/关闭返回 false。
 * 各页面删除、停用、启用等危险或状态变更操作共用，通过入参传入提示语与按钮文案。
 */
export async function confirmAction(message: string, options: ConfirmOptions = {}): Promise<boolean> {
  const { title = '提示', confirmText = '确定', danger = false, type = 'warning' } = options
  try {
    await ElMessageBox.confirm(message, title, {
      type,
      confirmButtonText: confirmText,
      ...(danger ? { confirmButtonClass: 'el-button--danger' } : {})
    })
    return true
  } catch {
    return false
  }
}
