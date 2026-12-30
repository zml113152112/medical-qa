<template>
  <encyclopedia-page ref="page" v-bind="config" />
</template>

<script>
import EncyclopediaPage from '../../components/EncyclopediaPage.vue'
import { getEncyclopediaConfig } from '../../utils/encyclopediaConfig'

export default {
  components: { EncyclopediaPage },
  data() {
    return { config: getEncyclopediaConfig('EXAMINATION') }
  },
  onLoad(options) {
    this.config = getEncyclopediaConfig((options && options.type) || 'EXAMINATION')
  },
  onPullDownRefresh() {
    const page = this.$refs.page
    if (!page) { uni.stopPullDownRefresh(); return }
    page.loadData().finally(() => uni.stopPullDownRefresh())
  }
}
</script>
