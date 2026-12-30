<template>
  <el-tag :type="meta.type" size="small" effect="light" disable-transitions>
    {{ meta.label }}
  </el-tag>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { statusMeta } from '@/utils/constants'

const props = defineProps({
  group: { type: String, required: true },
  value: { type: String, default: '' }
})
const meta = computed(() => statusMeta(props.group, props.value))
</script>
