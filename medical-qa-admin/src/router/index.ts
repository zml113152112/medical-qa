import { createRouter, createWebHashHistory, type RouteRecordRaw } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import AdminLayout from '@/layout/AdminLayout.vue'

export interface AppRouteMeta {
  title?: string
  icon?: string
  hidden?: boolean
  public?: boolean
  roles?: string[]
  activeMenu?: string
}

declare module 'vue-router' {
  interface RouteMeta extends AppRouteMeta {}
}

const ADMIN = ['ADMIN']
/** 知识库只读 + 审核：管理员 / 医学审核员 / AI 智能审核员 */
const BOTH = ['ADMIN', 'REVIEWER', 'AI_REVIEWER']

export const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/LoginView.vue'),
    meta: { title: '登录', hidden: true, public: true }
  },
  {
    path: '/',
    component: AdminLayout,
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'Dashboard',
        component: () => import('@/views/DashboardView.vue'),
        meta: { title: '首页看板', icon: 'DataBoard', roles: ADMIN }
      },
      {
        path: 'token-usage',
        name: 'TokenUsage',
        component: () => import('@/views/TokenUsageView.vue'),
        meta: { title: 'Token 统计', icon: 'Coin', roles: ADMIN }
      },
      {
        path: 'document',
        name: 'Document',
        component: () => import('@/views/DocumentListView.vue'),
        meta: { title: '文档管理', icon: 'Document', roles: BOTH }
      },
      {
        path: 'document/upload',
        name: 'DocumentUpload',
        component: () => import('@/views/DocumentUploadView.vue'),
        meta: { title: '上传文档', hidden: true, roles: ADMIN, activeMenu: '/document' }
      },
      {
        path: 'document/:id',
        name: 'DocumentDetail',
        component: () => import('@/views/DocumentDetailView.vue'),
        meta: { title: '文档详情', hidden: true, roles: BOTH, activeMenu: '/document' }
      },
      {
        path: 'chunk',
        name: 'Chunk',
        component: () => import('@/views/ChunkView.vue'),
        meta: { title: '切片管理', icon: 'Grid', roles: BOTH }
      },
      {
        path: 'review',
        name: 'Review',
        component: () => import('@/views/ReviewView.vue'),
        meta: { title: '审核中心', icon: 'Stamp', roles: BOTH }
      },
      {
        path: 'category',
        name: 'Category',
        component: () => import('@/views/CategoryView.vue'),
        meta: { title: '知识分类', icon: 'FolderOpened', roles: BOTH }
      },
      {
        path: 'tag',
        name: 'Tag',
        component: () => import('@/views/TagView.vue'),
        meta: { title: '标签管理', icon: 'PriceTag', roles: BOTH }
      },
      {
        path: 'parse-task',
        name: 'ParseTask',
        component: () => import('@/views/ParseTaskView.vue'),
        meta: { title: '解析任务', icon: 'Operation', roles: BOTH }
      },
      {
        path: 'user',
        name: 'UserManage',
        component: () => import('@/views/UserManageView.vue'),
        meta: { title: '用户管理', icon: 'UserFilled', roles: ADMIN }
      },
      {
        path: 'mini-user',
        name: 'MiniUserManage',
        component: () => import('@/views/MiniUserManageView.vue'),
        meta: { title: '小程序用户', icon: 'Avatar', roles: ADMIN }
      },
      {
        path: 'role',
        name: 'RoleManage',
        component: () => import('@/views/RolePermissionView.vue'),
        meta: { title: '角色权限', icon: 'Key', roles: ADMIN }
      },
      {
        path: 'audit-log',
        name: 'AuditLog',
        component: () => import('@/views/AuditLogView.vue'),
        meta: { title: '操作日志', icon: 'Tickets', roles: ADMIN }
      },
      {
        path: 'search-gaps',
        name: 'SearchGaps',
        component: () => import('@/views/SearchGapView.vue'),
        meta: { title: '搜索空白与采集建议', icon: 'Search', roles: ADMIN }
      },
      {
        path: 'vectorization',
        name: 'Vectorization',
        component: () => import('@/views/VectorizationView.vue'),
        meta: { title: '向量化与 RAG', icon: 'MagicStick', roles: BOTH }
      },
      {
        path: 'public-preview',
        name: 'PublicPreview',
        component: () => import('@/views/PublicPreviewView.vue'),
        meta: { title: 'C 端预览', icon: 'View', roles: BOTH }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/dashboard',
    meta: { hidden: true }
  }
]

export interface MenuItem {
  path: string
  title: string
  icon: string
}

/** 由路由表生成侧边栏菜单（只展示有权限且未隐藏的项）。 */
export function visibleMenus(roleCode: string): MenuItem[] {
  const root = routes.find((r) => r.path === '/')
  const children = root?.children || []
  return children
    .filter((r) => !r.meta?.hidden && (!r.meta?.roles || r.meta.roles.includes(roleCode)))
    .map((r) => ({
      path: `/${r.path}`,
      title: r.meta?.title || '',
      icon: r.meta?.icon || ''
    }))
}

const router = createRouter({
  history: createWebHashHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

router.beforeEach(async (to) => {
  const store = useUserStore()
  if (to.meta?.public) {
    if (store.logged) return { path: store.isAdmin ? '/dashboard' : '/review' }
    return true
  }
  if (!store.logged) return { path: '/login', query: { redirect: to.fullPath } }
  if (!store.user) {
    try {
      await store.fetchCurrent()
    } catch {
      // request 拦截器已清理 token 并提示
      return { path: '/login' }
    }
  }
  const roles = to.meta?.roles
  if (roles?.length && !roles.includes(store.roleCode)) {
    ElMessage.warning('当前角色无权访问该页面')
    return { path: store.isAdmin ? '/dashboard' : '/review' }
  }
  return true
})

router.afterEach((to) => {
  document.title = to.meta?.title ? `${to.meta.title} · 医疗健康知识库管理后台` : '医疗健康知识库管理后台'
})

export default router
