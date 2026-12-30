<template>
  <div class="login-page">
    <div class="login-panel">
      <div class="login-brand">
        <el-icon :size="40" color="#ffffff"><FirstAidKit /></el-icon>
        <h1>医疗健康知识库管理后台</h1>
        <p>Medical QA Knowledge Management Console</p>
        <ul>
          <li>文档上传 · 解析 · 切片 · 审核 · 发布全链路</li>
          <li>分类 / 标签 / 版本 / 审计日志统一治理</li>
          <li>只让审核通过的医学内容进入检索白名单</li>
        </ul>
      </div>
      <div class="login-form-wrap">
        <h2>账号登录</h2>
        <p class="mqa-muted">请使用管理员或审核员账号登录</p>
        <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @keyup.enter="onSubmit">
          <el-form-item label="用户名" prop="username">
            <el-input v-model="form.username" size="large" placeholder="请输入用户名" :prefix-icon="User" clearable />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" size="large" type="password" placeholder="请输入密码"
                      :prefix-icon="Lock" show-password clearable />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" size="large" style="width: 100%" :loading="loading" @click="onSubmit">
              登 录
            </el-button>
          </el-form-item>
        </el-form>
        <div class="mqa-hint">
          演示账号：<b>admin</b> / <b>CHANGE_ME_ADMIN_PASSWORD</b>（由后端 <span class="mqa-mono">medical.knowledge.auth.default-admin-password</span>
          配置初始化，生产环境必须覆盖）。Token 为内存存储，后端重启后需重新登录。
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { User, Lock } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const formRef = ref<FormInstance>()
const loading = ref(false)
const form = reactive({ username: '', password: '' })
const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

async function onSubmit() {
  const valid = await formRef.value?.validate().catch(() => false) ?? false
  if (!valid) return
  loading.value = true
  try {
    const data = await userStore.login({ username: form.username, password: form.password })
    ElMessage.success(`欢迎回来，${data.user?.nickname || data.user?.username}`)
    const redirect = route.query.redirect
    router.push(redirect && !String(redirect).startsWith('/login') ? String(redirect) : (userStore.isAdmin ? '/dashboard' : '/review'))
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100%; display: flex; align-items: center; justify-content: center;
  background: linear-gradient(135deg, #12304a 0%, #1677a6 55%, #16a085 100%);
  padding: 24px;
}
.login-panel {
  width: 900px; max-width: 100%; min-height: 460px; display: grid; grid-template-columns: 1fr 1fr;
  background: #fff; border-radius: 14px; overflow: hidden; box-shadow: 0 18px 50px rgba(0, 0, 0, .22);
}
.login-brand { background: linear-gradient(160deg, #16324a, #1677a6); color: #fff; padding: 48px 40px; }
.login-brand h1 { font-size: 24px; margin: 18px 0 6px; line-height: 1.4; }
.login-brand p { color: #a9d6ea; font-size: 12px; letter-spacing: 1px; margin: 0 0 32px; }
.login-brand ul { padding-left: 18px; margin: 0; color: #d5e9f4; font-size: 13px; line-height: 2.2; }
.login-form-wrap { padding: 56px 48px; }
.login-form-wrap h2 { margin: 0 0 4px; font-size: 22px; }
.login-form-wrap > p { margin: 0 0 28px; }
@media (max-width: 760px) {
  .login-panel { grid-template-columns: 1fr; }
  .login-brand { display: none; }
  .login-form-wrap { padding: 36px 28px; }
}
</style>
