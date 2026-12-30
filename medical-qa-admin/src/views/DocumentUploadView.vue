<template>
  <div class="mqa-page">
    <PageHeader title="上传文档" description="一次请求完成创建文档、保存原文件、写入 v1.0 版本快照并创建异步解析任务">
      <template #actions>
        <el-button :icon="Back" @click="router.push('/document')">返回列表</el-button>
      </template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="16">
        <div class="mqa-card mqa-table-card">
          <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
            <h3 class="mqa-section-title">原文件</h3>
            <el-form-item label="选择文件" prop="file">
              <el-upload
                class="mqa-upload"
                drag
                :auto-upload="false"
                :limit="1"
                :show-file-list="true"
                :on-change="onFileChange"
                :on-remove="onFileRemove"
                :on-exceed="onExceed"
                :accept="acceptString"
              >
                <el-icon class="el-icon--upload" :size="42"><UploadFilled /></el-icon>
                <div class="el-upload__text">拖拽文件到此处，或 <em>点击选择</em></div>
                <template #tip>
                  <div class="el-upload__tip">
                    支持 {{ ALLOWED_FILE_TYPES.join(' / ') }}，单个文件不超过 {{ MAX_FILE_SIZE_MB }}MB；
                    服务端会做后缀 / MIME / 魔数 / 大小 / SHA-256 去重检查，重复文件返回 3011。
                  </div>
                </template>
              </el-upload>
            </el-form-item>

            <h3 class="mqa-section-title" style="margin-top: 24px">文档元数据</h3>
            <el-row :gutter="12">
              <el-col :xs="24" :sm="12">
                <el-form-item label="文档标题" prop="title">
                  <el-input v-model="form.title" placeholder="缺省取文件名，最长 512 字符" clearable />
                </el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="所属分类" prop="categoryId">
                  <el-select v-model="form.categoryId" filterable placeholder="请选择分类" style="width: 100%">
                    <el-option v-for="c in categories" :key="c.id" :label="c.label" :value="c.id" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="文档来源"><el-input v-model="form.source" placeholder="如：国家卫健委" clearable /></el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="发布机构"><el-input v-model="form.publisher" placeholder="如：国家心血管病中心" clearable /></el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="来源地址"><el-input v-model="form.sourceUrl" placeholder="https://..." clearable /></el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="版本号"><el-input v-model="form.version" placeholder="默认 v1.0" clearable /></el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="发布日期">
                  <el-date-picker v-model="form.publishDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="生效日期">
                  <el-date-picker v-model="form.effectiveDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="失效日期">
                  <el-date-picker v-model="form.expireDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :xs="24" :sm="12">
                <el-form-item label="标签">
                  <el-select v-model="form.tagIds" multiple filterable remote reserve-keyword
                             :remote-method="searchTagOptions" :loading="tagLoading"
                             placeholder="输入标签名称前缀搜索（可多选）" style="width: 100%">
                    <el-option v-for="t in tags" :key="t.id" :label="t.tagName" :value="t.id" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item label="变更说明">
                  <el-input v-model="form.changeNote" type="textarea" :rows="2" maxlength="1024" show-word-limit
                            placeholder="本次版本的变更说明（写入版本快照）" />
                </el-form-item>
              </el-col>
            </el-row>

            <el-form-item>
              <el-button type="primary" :icon="Upload" :loading="submitting" @click="onSubmit">提交上传</el-button>
              <el-button @click="onReset">重置</el-button>
            </el-form-item>
          </el-form>
        </div>
      </el-col>

      <el-col :xs="24" :lg="8">
        <div class="mqa-card mqa-table-card">
          <h3 class="mqa-section-title">解析进度</h3>
          <div v-if="!uploadResult" class="mqa-hint">
            上传成功后返回 <span class="mqa-mono">documentId / fileId / parseTaskId</span>，前端通过
            <span class="mqa-mono">GET /knowledge/parse/task/{id}</span> 轮询直到 PARSED 或 FAILED。<br><br>
            服务端按需求第 8 章执行：类型与安全检查 → 文档解析 → 内容清洗 → 结构化提取 → 知识切片（500~800 Token / 80~120 重叠）。
          </div>
          <template v-else>
            <el-descriptions :column="1" size="small" border>
              <el-descriptions-item label="文档 ID"><span class="mqa-mono">{{ uploadResult.documentId }}</span></el-descriptions-item>
              <el-descriptions-item label="解析任务 ID"><span class="mqa-mono">{{ uploadResult.parseTaskId }}</span></el-descriptions-item>
              <el-descriptions-item label="版本">{{ uploadResult.version }}</el-descriptions-item>
              <el-descriptions-item label="文件指纹 SHA-256">
                <span class="mqa-mono">{{ truncate(uploadResult.fileHash, 24) }}</span>
              </el-descriptions-item>
            </el-descriptions>
            <div style="margin-top: 18px">
              <div class="mqa-flex">
                <StatusTag group="task" :value="task.status" />
                <span class="mqa-grow" />
                <span class="mqa-muted">{{ PARSE_STAGE_TEXT[task.stage] || task.stage || '-' }}</span>
              </div>
              <el-progress :percentage="task.progress || 0" :status="progressStatus" :stroke-width="16" style="margin-top: 12px" />
              <el-steps :active="stageIndex" finish-status="success" align-center direction="vertical" style="margin-top: 16px">
                <el-step v-for="s in PARSE_STAGES" :key="s" :title="PARSE_STAGE_TEXT[s]" />
              </el-steps>
              <el-alert v-if="task.errorMessage" type="error" :closable="false" :title="task.errorMessage" style="margin-top: 12px" />
              <div class="mqa-flex" style="margin-top: 16px">
                <el-button type="primary" plain :icon="Document" @click="router.push(`/document/${uploadResult.documentId}`)">
                  查看文档详情
                </el-button>
                <el-button :icon="Grid" @click="router.push({ path: '/chunk', query: { documentId: uploadResult.documentId } })">
                  查看切片
                </el-button>
              </div>
            </div>
          </template>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref, computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules, type UploadFile } from 'element-plus'
import { Upload, Back, Document, Grid } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import { documentApi } from '@/api/document'
import { categoryApi } from '@/api/category'
import { tagApi } from '@/api/tag'
import { pollParseTask } from '@/api/parseTask'
import { ALLOWED_FILE_TYPES, MAX_FILE_SIZE_MB, PARSE_STAGES, PARSE_STAGE_TEXT, flattenCategoryTree } from '@/utils/constants'
import { truncate } from '@/utils/format'
import type { CategoryOption, DocumentVO, TagVO } from '@/types/models'

const router = useRouter()
const formRef = ref<FormInstance>()
const submitting = ref(false)
const categories = ref<CategoryOption[]>([])
const tags = ref<TagVO[]>([])
const tagLoading = ref(false)
const file = ref<File | null>(null)
const uploadResult = ref<DocumentVO | null>(null)
const task = reactive<Record<string, any>>({ status: 'PENDING', stage: 'UPLOADED', progress: 0, errorMessage: '' })
const acceptString = ALLOWED_FILE_TYPES.map((t) => `.${t}`).join(',')

const emptyForm = () => ({
  title: '', categoryId: '', source: '', publisher: '', sourceUrl: '', version: 'v1.0',
  publishDate: '', effectiveDate: '', expireDate: '', tagIds: [], changeNote: ''
})
const form = reactive<Record<string, any>>(emptyForm())
const rules: FormRules = {
  categoryId: [{ required: true, message: '请选择所属分类', trigger: 'change' }],
  title: [{ max: 512, message: '标题不能超过 512 字符', trigger: 'blur' }]
}

const stageIndex = computed(() => Math.max(0, PARSE_STAGES.indexOf(task.stage)))
const progressStatus = computed<'success' | 'exception' | undefined>(() =>
  task.status === 'FAILED' ? 'exception' : task.status === 'PARSED' ? 'success' : undefined
)

function onFileChange(uploadFile: UploadFile): void {
  const raw = uploadFile.raw
  if (!raw) return
  const ext = uploadFile.name?.split('.').pop()?.toLowerCase() || ''
  if (!ALLOWED_FILE_TYPES.includes(ext)) {
    ElMessage.error(`不支持的文件类型 .${ext}，仅支持 ${ALLOWED_FILE_TYPES.join(' / ')}`)
    return
  }
  if (raw.size > MAX_FILE_SIZE_MB * 1024 * 1024) {
    ElMessage.error(`文件超过 ${MAX_FILE_SIZE_MB}MB 限制`)
    return
  }
  file.value = raw
  if (!form.title) form.title = uploadFile.name.replace(/\.[^.]+$/, '')
}
function onFileRemove(): void { file.value = null }
function onExceed(): void { ElMessage.warning('一次只能上传一个文件，请先移除已有文件') }

async function onSubmit() {
  const valid = await formRef.value?.validate().catch(() => false) ?? false
  if (!valid) return
  const uploadFile = file.value
  if (!uploadFile) { ElMessage.warning('请先选择要上传的文件'); return }
  if (form.effectiveDate && form.expireDate && form.expireDate < form.effectiveDate) {
    ElMessage.warning('失效日期必须不早于生效日期'); return
  }
  submitting.value = true
  uploadResult.value = null
  Object.assign(task, { status: 'PENDING', stage: 'UPLOADED', progress: 0, errorMessage: '' })
  try {
    const res = await documentApi.upload(uploadFile, form)
    uploadResult.value = res
    ElMessage.success('上传成功，正在异步解析…')
    const finalTask = await pollParseTask(res.parseTaskId, {
      onProgress: (t) => Object.assign(task, {
        status: t.status, stage: t.stage, progress: t.progress || 0,
        errorMessage: t.errorMessage || ''
      })
    })
    if (finalTask.status === 'PARSED') ElMessage.success(`解析完成，共生成 ${finalTask.chunkCount || 0} 个切片`)
    else ElMessage.error('解析失败，可在解析任务页重试')
  } finally {
    submitting.value = false
  }
}

function onReset() {
  Object.assign(form, emptyForm())
  file.value = null
  uploadResult.value = null
  formRef.value?.clearValidate()
}

/** 标签下拉远程搜索（最多 50 条），不再全量加载 */
async function searchTagOptions(keyword: string) {
  tagLoading.value = true
  try {
    tags.value = (await tagApi.options({ keyword: keyword || '', limit: 50 })) || []
  } catch { tags.value = [] } finally { tagLoading.value = false }
}

onMounted(async () => {
  try {
    const tree = await categoryApi.tree()
    categories.value = flattenCategoryTree(tree)
  } catch { /* 拦截器已提示 */ }
})
</script>

<style scoped>
.mqa-upload :deep(.el-upload-dragger) { width: 100%; }
.mqa-upload :deep(.el-upload) { width: 100%; }
.mqa-upload :deep(.el-upload-list__item-name) { word-break: break-all; }
</style>
