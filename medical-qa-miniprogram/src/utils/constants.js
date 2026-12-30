/**
 * 小程序端常量、接口配置与离线示例数据。
 *
 * 数据来源优先级（见 services/api.js、utils/storage.js）：
 * 1. 真实后端：/api/v1/knowledge/public/* 的 C 端公开只读接口（第二阶段 32~34），
 *    强制白名单过滤，只返回审核通过、已发布、有效期内的知识；
 * 2. 后端不可达或暂无数据时，回退到本文件的科普示例数据，并在页面明确标注「示例数据」，
 *    避免把示例内容误当作已审核知识展示。
 */

/**
 * 默认后端 API 地址（Docker 全栈网关 8088）。
 * 微信开发者工具模拟器可直接访问 localhost；真机调试请在「我的 → 服务地址设置」填局域网 IP（如 http://192.168.x.x:8088）
 * 或修改此处，并在小程序管理后台配置 request 合法域名。
 */
export const API_BASE_URL = 'http://localhost:8088/api/v1'

/** 存储键（集中定义，避免各页面硬编码） */
export const STORAGE_KEYS = {
  apiBase: 'mqa_api_base',
  favorites: 'favorite_knowledge',
  recentSearch: 'mqa_recent_search',
  currentSession: 'current_session',
  pendingQuestion: 'pending_question',
  openHistory: 'open_history',
  historyCache: 'mqa_history_cache',
  // 小程序用户（C 端令牌、资料缓存、设备标识）
  miniToken: 'mqa_mini_token',
  miniUser: 'mqa_mini_user',
  deviceId: 'mqa_device_id'
}

/** 分类类型：与 medical_category.category_type 及 CategoryService 校验一致 */
export const CATEGORY_TYPES = {
  DISEASE: '疾病百科',
  DRUG: '药品百科',
  EXAMINATION: '检查检验百科',
  ARTICLE: '健康科普文章',
  OTHER: '其他'
}

/** 百科页主题词：C 端检索接口按内容 ILIKE 匹配，用主题词拉取真实白名单切片 */
export const ENCYCLOPEDIA_TOPICS = {
  DISEASE: ['高血压', '糖尿病', '感冒', '血压', '血糖', '症状', '预防', '就医'],
  DRUG: ['布洛芬', '说明书', '用药', '禁忌', '注意事项', '药品'],
  EXAMINATION: ['血常规', '检查', '血糖', '心电图', '指标', '参考范围'],
  ARTICLE: ['健康', '科普', '管理', '常识']
}

/** 首页/搜索页推荐检索词，用于从真实库汇总「健康科普推荐」 */
export const RECOMMEND_KEYWORDS = ['高血压', '糖尿病', '血常规', '健康']

/** 数据回退提示 */
export const FALLBACK_NOTICE = '当前展示科普示例数据（后端未连接或知识库暂无已发布内容），不代表已审核医学资料。'

/** 所有页面统一展示的科普用途声明 */
export const DISCLAIMER =
  '本小程序仅用于健康知识科普，不构成医疗诊断、处方或个体化治疗建议，不能替代医生。如有不适请及时就医。'

export const HOT_QUESTIONS = [
  '什么是高血压？',
  '糖尿病的日常管理常识',
  '普通感冒一般如何护理？',
  '血常规检查报告怎么看？',
  '布洛芬说明书有哪些注意事项？'
]

export const CATEGORY_ENTRIES = [
  { key: 'disease', name: '疾病百科', desc: '常见疾病科普', icon: '/static/icons/cat-disease.png', url: '/pages/disease/disease' },
  { key: 'drug', name: '药品百科', desc: '说明书知识', icon: '/static/icons/cat-drug.png', url: '/pages/drug/drug' },
  { key: 'examination', name: '检查检验', desc: '指标含义科普', icon: '/static/icons/cat-examination.png', url: '/pages/examination/examination' }
]

export const DISEASE_CATEGORIES = [
  { code: 'CARDIO', name: '心血管' },
  { code: 'RESPIRATORY', name: '呼吸系统' },
  { code: 'DIGESTIVE', name: '消化系统' },
  { code: 'ENDOCRINE', name: '内分泌' },
  { code: 'NEURO', name: '神经系统' },
  { code: 'OTHER', name: '其他常见' }
]

/** 疾病百科示例数据（科普用途，不用于诊断） */
export const DISEASE_DATA = [
  {
    id: 'D001', category: 'CARDIO', name: '高血压',
    intro: '以体循环动脉血压持续升高为主要特征的常见慢性疾病，需要长期规范管理。',
    symptoms: '部分人可无明显不适，也可能出现头晕、头痛、心悸等，不能凭症状自行判断。',
    prevention: '低盐饮食、规律运动、控制体重、戒烟限酒、定期测量血压。',
    medical: '请到正规医疗机构由医生评估，遵医嘱进行血压管理与随访。',
    source: '《中国高血压防治指南》科普摘要', publisher: '国家心血管病中心', version: 'v1.0', page: '第 1 章'
  },
  {
    id: 'D002', category: 'ENDOCRINE', name: '糖尿病',
    intro: '一组以血糖水平升高为特征的代谢性疾病，日常管理与定期监测很重要。',
    symptoms: '常见表现包括多饮、多尿、体重变化等，确诊需由医生结合检查结果判断。',
    prevention: '合理膳食、规律运动、保持健康体重、定期体检。',
    medical: '由医生制定个体化管理方案，请勿自行调整药物或剂量。',
    source: '《糖尿病健康管理科普读本》', publisher: '中华医学会糖尿病学分会', version: 'v1.0', page: '第 2 节'
  },
  {
    id: 'D003', category: 'RESPIRATORY', name: '普通感冒',
    intro: '多由病毒引起的常见上呼吸道感染，通常具有自限性。',
    symptoms: '鼻塞、流涕、咽痛、咳嗽、低热等，症状相似不代表病因相同。',
    prevention: '勤洗手、保持通风、规律作息、避免密切接触呼吸道感染者。',
    medical: '症状持续加重或出现呼吸困难时应及时就医。',
    source: '《常见呼吸道疾病科普手册》', publisher: '中国疾控中心', version: 'v1.0', page: '第 3 章'
  },
  {
    id: 'D004', category: 'DIGESTIVE', name: '胃食管反流',
    intro: '胃内容物反流至食管引起不适的常见消化系统问题。',
    symptoms: '烧心、反酸、胸骨后不适等，胸痛等症状需先排除急症。',
    prevention: '规律饮食、避免睡前进食、控制体重、减少诱发食物。',
    medical: '由医生判断是否需要进一步检查与治疗。',
    source: '《消化系统常见疾病科普读本》', publisher: '中华医学会消化病学分会', version: 'v1.0', page: '第 2 章'
  },
  {
    id: 'D005', category: 'NEURO', name: '偏头痛',
    intro: '常见的反复发作性头痛，诱因与表现因人而异。',
    symptoms: '单侧搏动性头痛、畏光畏声、恶心等，突发剧烈头痛需立即就医。',
    prevention: '规律作息、记录诱因、减少熬夜与过量咖啡因。',
    medical: '由医生评估头痛类型并制定管理方案。',
    source: '《神经系统常见症状科普手册》', publisher: '中华医学会神经病学分会', version: 'v1.0', page: '第 4 章'
  },
  {
    id: 'D006', category: 'OTHER', name: '过敏性鼻炎',
    intro: '接触过敏原后出现的鼻黏膜炎症反应，属于常见慢性疾病。',
    symptoms: '打喷嚏、清水样鼻涕、鼻痒、鼻塞等。',
    prevention: '明确并尽量避免过敏原、保持室内清洁、注意季节防护。',
    medical: '由医生评估后给出规范管理建议。',
    source: '《常见过敏性疾病科普读本》', publisher: '中华医学会变态反应学分会', version: 'v1.0', page: '第 1 章'
  }
]

/** 药品百科示例数据：不推荐处方药、不给出剂量、不调整用药方案 */
export const DRUG_DATA = [
  {
    id: 'M001', name: '布洛芬', category: '解热镇痛类（非甾体抗炎药）',
    usage: '常见于解热镇痛类药品说明书，用于缓解发热与轻中度疼痛相关症状的科普说明。',
    manual: '使用前应完整阅读药品说明书，关注适应症、用法用量、不良反应与有效期。',
    caution: '对本品过敏者、特定人群与合并用药情况需咨询医生或药师；不建议自行长期或叠加使用。',
    taboo: '说明书列明的禁忌人群禁止使用；出现严重不适立即停药并就医。',
    source: '《常见非处方药说明书知识汇编》', publisher: '国家药监局科普资料', version: 'v1.0', page: '第 5 章'
  },
  {
    id: 'M002', name: '对乙酰氨基酚', category: '解热镇痛类',
    usage: '常见于解热镇痛类药品说明书，用于发热与疼痛症状的科普说明。',
    manual: '注意不同复方制剂可能含相同成分，避免重复用药，具体以说明书为准。',
    caution: '肝肾功能异常、饮酒及合并用药者应先咨询医生或药师。',
    taboo: '说明书列明的禁忌人群禁止使用。',
    source: '《常见非处方药说明书知识汇编》', publisher: '国家药监局科普资料', version: 'v1.0', page: '第 5 章'
  },
  {
    id: 'M003', name: '口服补液盐', category: '水电解质平衡类',
    usage: '用于腹泻等情况时补充水分与电解质的科普说明。',
    manual: '按说明书要求配制与保存，配制后注意有效期。',
    caution: '严重脱水、持续呕吐或意识异常者应立即就医。',
    taboo: '说明书列明的禁忌情况禁止使用。',
    source: '《家庭常用药科普读本》', publisher: '中国药学会科普资料', version: 'v1.0', page: '第 3 章'
  }
]

/** 检查检验百科示例数据：不根据单项指标判断疾病 */
export const EXAM_DATA = [
  {
    id: 'E001', name: '血常规', purpose: '了解血液中细胞成分的一般情况，是最常见的血液检查之一。',
    prepare: '一般无需特殊准备，具体以医疗机构要求为准。',
    process: '采集静脉血或末梢血后由检验科完成检测并出具报告。',
    indicators: '白细胞、红细胞、血红蛋白、血小板等，各有参考范围。',
    source: '《临床检验报告科普解读》', publisher: '中华医学会检验医学分会', version: 'v1.0', page: '第 4 章'
  },
  {
    id: 'E002', name: '空腹血糖', purpose: '了解空腹状态下血糖水平的常用检查。',
    prepare: '通常需空腹 8 小时以上，具体遵医嘱。',
    process: '采集静脉血后检测，结果需结合临床情况解读。',
    indicators: '血糖值需对照参考范围，单项结果不能单独用于诊断。',
    source: '《临床检验报告科普解读》', publisher: '中华医学会检验医学分会', version: 'v1.0', page: '第 4 章'
  },
  {
    id: 'E003', name: '心电图', purpose: '记录心脏电活动，用于心脏相关症状的辅助评估。',
    prepare: '检查前保持安静，避免剧烈运动与情绪紧张。',
    process: '平卧后安放电极，短时间完成记录。',
    indicators: '心率、节律、波形等需由医生结合症状综合判断。',
    source: '《常见检查项目科普手册》', publisher: '中华医学会心血管病学分会', version: 'v1.0', page: '第 2 章'
  }
]

export const ARTICLES = [
  { id: 'A001', title: '读懂血压数值：家庭测量的正确姿势', tag: '心血管', summary: '测量时间、姿势与记录方式的常见科普要点。' },
  { id: 'A002', title: '换季呼吸道防护的 5 个常识', tag: '呼吸', summary: '通风、洗手、作息与疫苗接种相关科普。' },
  { id: 'A003', title: '拿到体检报告后该关注什么', tag: '检查检验', summary: '参考范围、箭头含义与就医咨询的一般建议。' }
]
