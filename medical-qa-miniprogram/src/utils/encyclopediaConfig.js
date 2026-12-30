/**
 * 百科类页面配置（疾病 / 药品 / 检查检验）。
 * 三个页面共用 EncyclopediaPage 组件，仅通过各自的可序列化配置（入参）区分文案、示例数据与字段映射；
 * 不使用函数入参，确保 H5 与微信小程序端都能正常传递 props。
 */
import { DISEASE_DATA, DRUG_DATA, EXAM_DATA, DISEASE_CATEGORIES } from './constants'

const DISEASE_CATEGORY_NAME = DISEASE_CATEGORIES.reduce((map, c) => {
  map[c.code] = c.name
  return map
}, {})

export const ENCYCLOPEDIA_CONFIGS = {
  DISEASE: {
    type: 'DISEASE',
    title: '🩺 疾病百科',
    description: '按疾病分类浏览科普知识：疾病名称、简介、常见症状科普、预防知识与就医相关知识，并附参考资料。内容不用于诊断。',
    warning: '',
    loadingText: '正在加载已审核疾病知识…',
    emptyText: '该分类暂无已发布知识',
    moreText: '检索更多疾病知识 ›',
    contentLabel: '知识内容摘要',
    alwaysShowTabs: true,
    fallbackCategories: DISEASE_CATEGORIES,
    fallbackData: DISEASE_DATA,
    fallbackCategoryKey: 'category',
    fallbackTagKey: 'category',
    fallbackTagMap: DISEASE_CATEGORY_NAME,
    fallbackTagText: '',
    fallbackBriefKey: 'intro',
    fallbackFields: [
      { label: '疾病简介', key: 'intro' },
      { label: '常见症状科普', key: 'symptoms' },
      { label: '预防知识', key: 'prevention' },
      { label: '就医相关知识', key: 'medical' }
    ]
  },
  DRUG: {
    type: 'DRUG',
    title: '💊 药品百科',
    description: '提供药品名称、药品分类、基本用途、说明书知识、常见注意事项与禁忌信息，并附资料来源。',
    warning: '⚠️ 不根据用户个人症状推荐处方药、不给出剂量、不调整用药方案，具体用药请咨询医生或药师。',
    loadingText: '正在加载已审核药品知识…',
    emptyText: '暂无已发布的药品知识',
    moreText: '检索更多药品说明书知识 ›',
    contentLabel: '说明书知识内容',
    alwaysShowTabs: false,
    fallbackCategories: [],
    fallbackData: DRUG_DATA,
    fallbackCategoryKey: '',
    fallbackTagKey: 'category',
    fallbackTagMap: {},
    fallbackTagText: '',
    fallbackBriefKey: 'usage',
    fallbackFields: [
      { label: '药品基本用途', key: 'usage' },
      { label: '药品说明书知识', key: 'manual' },
      { label: '常见注意事项', key: 'caution' },
      { label: '禁忌信息', key: 'taboo' }
    ]
  },
  EXAMINATION: {
    type: 'EXAMINATION',
    title: '🧪 检查检验百科',
    description: '提供检查项目名称、检查目的、检查前准备、检查流程与常见指标含义，并附参考资料。',
    warning: '⚠️ 不得仅根据单项检查指标判断用户是否患有某种疾病，报告应由医生结合临床综合解读。',
    loadingText: '正在加载已审核检查检验知识…',
    emptyText: '暂无已发布的检查检验知识',
    moreText: '检索更多检查检验知识 ›',
    contentLabel: '检查知识内容',
    alwaysShowTabs: false,
    fallbackCategories: [],
    fallbackData: EXAM_DATA,
    fallbackCategoryKey: '',
    fallbackTagKey: '',
    fallbackTagMap: {},
    fallbackTagText: '检查检验',
    fallbackBriefKey: 'purpose',
    fallbackFields: [
      { label: '检查目的', key: 'purpose' },
      { label: '检查前准备', key: 'prepare' },
      { label: '检查流程', key: 'process' },
      { label: '常见指标含义', key: 'indicators' }
    ]
  }
}

export function getEncyclopediaConfig(type) {
  return ENCYCLOPEDIA_CONFIGS[type] || ENCYCLOPEDIA_CONFIGS.DISEASE
}
