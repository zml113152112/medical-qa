<template>
  <el-container class="mqa-layout">
    <el-aside :width="collapsed ? '64px' : '220px'" class="mqa-aside">
      <div class="mqa-logo" @click="router.push('/')">
        <el-icon :size="24" color="#4fc3f7"><FirstAidKit /></el-icon>
        <span v-if="!collapsed" class="mqa-logo-text">医疗知识库管理</span>
      </div>
      <el-menu
        :default-active="activeMenu"
        :collapse="collapsed"
        :collapse-transition="false"
        router
        background-color="#16324a"
        text-color="#b9cfe0"
        active-text-color="#ffffff"
        class="mqa-menu"
      >
        <el-menu-item v-for="item in menus" :key="item.path" :index="item.path">
          <el-icon><component :is="item.icon" /></el-icon>
          <template #title>{{ item.title }}</template>
        </el-menu-item>
      </el-menu>
      <div v-if="!collapsed" class="mqa-aside-foot">Medical QA Admin · V2.0</div>
    </el-aside>

    <el-container>
      <el-header class="mqa-header">
        <div class="mqa-flex">
          <el-icon class="mqa-collapse" :size="20" @click="collapsed = !collapsed">
            <component :is="collapsed ? 'Expand' : 'Fold'" />
          </el-icon>
          <el-breadcrumb separator="/">
            <el-breadcrumb-item>管理后台</el-breadcrumb-item>
            <el-breadcrumb-item>{{ route.meta.title || '首页' }}</el-breadcrumb-item>
          </el-breadcrumb>
        </div>
        <div class="mqa-flex">
          <span class="mqa-hint-tag">第二阶段 · 知识库管理</span>
          <el-dropdown @command="onCommand">
            <span class="mqa-user">
              <el-icon><User /></el-icon>
              {{ userStore.displayName }}
              <el-tag size="small" :type="userStore.isAdmin ? 'danger' : 'warning'" effect="dark">
                {{ userStore.roleCode }}
              </el-tag>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="refresh" :icon="Refresh">刷新登录信息</el-dropdown-item>
                <el-dropdown-item command="logout" :icon="SwitchButton" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>

      <el-main class="mqa-main">
        <router-view v-slot="{ Component }">
          <transition name="fade" mode="out-in">
            <component :is="Component" :key="route.fullPath" />
          </transition>
        </router-view>
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, SwitchButton } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { visibleMenus } from '@/router'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const collapsed = ref(false)

const menus = computed(() => visibleMenus(userStore.roleCode))
const activeMenu = computed(() => route.meta.activeMenu || route.path)

async function onCommand(command: string): Promise<void> {
  if (command === 'refresh') {
    await userStore.fetchCurrent()
    ElMessage.success('登录信息已刷新')
  } else if (command === 'logout') {
    await ElMessageBox.confirm('确认退出登录？', '提示', { type: 'warning' })
    await userStore.logout()
    router.push('/login')
  }
}
</script>

<style scoped>
.mqa-layout { height: 100%; }
.mqa-aside { background: var(--mqa-sidebar); transition: width .2s; overflow: hidden; display: flex; flex-direction: column; }
.mqa-logo {
  height: 60px; display: flex; align-items: center; gap: 10px; padding: 0 18px;
  color: #fff; cursor: pointer; border-bottom: 1px solid rgba(255, 255, 255, .08); white-space: nowrap;
}
.mqa-logo-text { font-size: 15px; font-weight: 600; letter-spacing: .5px; }
.mqa-menu { border-right: none; flex: 1; padding-top: 8px; }
.mqa-menu :deep(.el-menu-item.is-active) { background: var(--mqa-sidebar-active) !important; }
.mqa-aside-foot { padding: 14px 18px; color: #6d8ba5; font-size: 11px; white-space: nowrap; }
.mqa-header {
  height: 60px; background: #fff; border-bottom: 1px solid var(--mqa-border);
  display: flex; align-items: center; justify-content: space-between; padding: 0 20px;
}
.mqa-collapse { cursor: pointer; margin-right: 14px; color: var(--mqa-muted); }
.mqa-hint-tag { font-size: 12px; color: var(--mqa-muted); }
.mqa-user { display: flex; align-items: center; gap: 8px; cursor: pointer; font-size: 14px; outline: none; }
.mqa-main { padding: 16px; overflow-y: auto; background: var(--mqa-bg); }
.fade-enter-active, .fade-leave-active { transition: opacity .15s; }
.fade-enter-from, .fade-leave-to { opacity: 0; }
</style>
