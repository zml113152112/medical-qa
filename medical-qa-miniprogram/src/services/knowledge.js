/**
 * 知识数据聚合层：把 C 端 3 个公开只读接口组合成页面易用的数据。
 * 后端只提供「分类树 / 文档详情 / 关键词检索」，没有「按分类列出文档」接口，
 * 因此百科页用分类类型 + 主题词并发检索后按切片 ID 去重，得到真实白名单知识卡片。
 */
import { publicApi } from './api'
import { ENCYCLOPEDIA_TOPICS, RECOMMEND_KEYWORDS } from '../utils/constants'

/** 树形分类拍平为一维数组（保留层级深度，便于页面做 tab 与筛选） */
export function flattenCategories(nodes = [], depth = 0, out = []) {
  for (const node of nodes || []) {
    out.push({ ...node, depth })
    if (node.children && node.children.length) {
      flattenCategories(node.children, depth + 1, out)
    }
  }
  return out
}

export async function loadCategories(categoryType) {
  const tree = await publicApi.categories(categoryType)
  return { tree: tree || [], flat: flattenCategories(tree) }
}

/** 单个主题词检索，失败不阻塞其他主题词 */
function safeSearch(keyword, categoryType, pageSize = 50) {
  return publicApi.search({ keyword, categoryType, pageNum: 1, pageSize }).catch(() => null)
}

/** 百科页卡片：多主题词检索 → 按切片 ID 去重 → 按文档/章节顺序排序 */
export async function loadTopicCards(categoryType, topics, limit = 40) {
  const words = (topics && topics.length ? topics : ENCYCLOPEDIA_TOPICS[categoryType]) || []
  const results = await Promise.all(words.map((w) => safeSearch(w, categoryType)))
  const map = new Map()
  for (const result of results) {
    for (const item of (result && result.records) || []) {
      if (item && item.id && !map.has(String(item.id))) map.set(String(item.id), item)
    }
  }
  return Array.from(map.values())
    .sort((a, b) => String(a.documentId || '').localeCompare(String(b.documentId || '')))
    .slice(0, limit)
}

/** 首页推荐：按文档 ID 去重后的已发布知识，最多 limit 条 */
export async function loadRecommendations(limit = 5) {
  const results = await Promise.all(RECOMMEND_KEYWORDS.map((w) => safeSearch(w, undefined, 50)))
  const map = new Map()
  for (const result of results) {
    for (const item of (result && result.records) || []) {
      const id = String(item.documentId || '')
      if (id && !map.has(id)) map.set(id, item)
    }
  }
  return Array.from(map.values()).slice(0, limit)
}

/** 搜索页分页检索（返回 PageResult: records/total/pageNum/pageSize/pages） */
export function searchPage(params) {
  return publicApi.search(params)
}

/**
 * 百科页统一入口：真实分类树 + 主题词命中切片；后端不可达时返回 fallback=true，
 * 由页面回退到科普示例数据并明确标注，避免把示例误当作已审核知识。
 */
export async function loadEncyclopedia(categoryType, options = {}) {
  try {
    const { flat } = await loadCategories(categoryType)
    const hits = await loadTopicCards(categoryType, options.topics, options.limit || 40)
    return { categories: flat, hits, fallback: false, error: null }
  } catch (e) {
    return { categories: [], hits: [], fallback: true, error: e }
  }
}

export default { flattenCategories, loadCategories, loadTopicCards, loadRecommendations, searchPage, loadEncyclopedia }
