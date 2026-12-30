#!/usr/bin/env node
/**
 * 把儿童疾病 / 儿童用药语料（JSON）写入采集投稿箱（inbox），供 CollectorService 入库。
 *
 * 用法：
 *   node scripts/import-pediatric-inbox.js                 # 写入 inbox（默认第一批 24 条）
 *   node scripts/import-pediatric-inbox.js --corpus data/collector/corpus/xxx.json   # 指定语料文件
 *   node scripts/import-pediatric-inbox.js --archive       # 入库成功后把 inbox 新文件移至归档目录（按语料文件名）
 *   node scripts/import-pediatric-inbox.js --check         # 仅核对 JSON 条目与 inbox/archive 文件
 *
 * 语料文件默认：data/collector/corpus/pediatric-2026-12-26.json（儿童疾病+用药第一批）
 * 第二批：data/collector/corpus/pediatric-drugs-2-2026-12-26.json（儿童用药补充 14 条）
 * 生成格式（InboxDirectorySource 识别）：
 *   标题：... / 来源机构：... / 来源：... / 分类编码：... / 标签：... / 发布日期：... / 原文链接：...
 *   （空行后为正文）
 */
const fs = require('node:fs')
const path = require('node:path')

const ROOT = path.resolve(__dirname, '..')
const args = new Set(process.argv.slice(2))
function argValue(flag) {
  const i = process.argv.indexOf(flag)
  return i > 0 && process.argv[i + 1] ? path.resolve(process.argv[i + 1]) : null
}
const CORPUS = argValue('--corpus') || path.join(ROOT, 'data', 'collector', 'corpus', 'pediatric-2026-12-26.json')
const INBOX = path.join(ROOT, 'data', 'collector', 'inbox')
const ARCHIVE = path.join(ROOT, 'data', 'collector', 'archive', path.basename(CORPUS, '.json'))

function loadItems() {
  const items = JSON.parse(fs.readFileSync(CORPUS, 'utf8'))
  if (!Array.isArray(items) || items.length === 0) throw new Error('语料 JSON 为空或不是数组')
  const seen = new Set()
  for (const it of items) {
    for (const k of ['fileName', 'title', 'categoryCode', 'content']) {
      if (!it[k] || !String(it[k]).trim()) throw new Error(`条目缺少字段 ${k}: ${JSON.stringify(it).slice(0, 80)}`)
    }
    if (seen.has(it.fileName)) throw new Error(`fileName 重复: ${it.fileName}`)
    seen.add(it.fileName)
    if (!/\.(txt|md)$/i.test(it.fileName)) throw new Error(`fileName 需为 .txt/.md: ${it.fileName}`)
  }
  return items
}

function render(it) {
  return [
    `标题：${it.title}`,
    `来源机构：${it.publisher || '儿童健康知识库（指南要点整理）'}`,
    `来源：${it.source || ''}`,
    `分类编码：${it.categoryCode}`,
    `标签：${(it.tags || []).join(',')}`,
    `发布日期：${it.publishDate || ''}`,
    `原文链接：${it.sourceUrl || ''}`,
    '',
    it.content.trim(),
    ''
  ].join('\n')
}

;(() => {
  const items = loadItems()
  console.log(`语料条目: ${items.length}（${CORPUS}）`)

  if (args.has('--check')) {
    const inInbox = items.filter((it) => fs.existsSync(path.join(INBOX, it.fileName))).length
    const inArchive = items.filter((it) => fs.existsSync(path.join(ARCHIVE, it.fileName))).length
    console.log(`inbox: ${inInbox}/${items.length}，archive: ${inArchive}/${items.length}`)
    return
  }

  if (args.has('--archive')) {
    fs.mkdirSync(ARCHIVE, { recursive: true })
    let moved = 0
    for (const it of items) {
      const src = path.join(INBOX, it.fileName)
      if (fs.existsSync(src)) {
        fs.renameSync(src, path.join(ARCHIVE, it.fileName))
        moved++
      }
    }
    console.log(`已归档 ${moved} 个投稿箱文件 -> ${ARCHIVE}`)
    return
  }

  fs.mkdirSync(INBOX, { recursive: true })
  for (const it of items) fs.writeFileSync(path.join(INBOX, it.fileName), render(it), 'utf8')
  console.log(`已写入 ${items.length} 个文件到投稿箱: ${INBOX}`)
  console.log('下一步：以管理员 POST /api/v1/knowledge/collector/run {"source":"inbox","autoPublish":true}')
})()
