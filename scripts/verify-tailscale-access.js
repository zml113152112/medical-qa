#!/usr/bin/env node
/**
 * 验证本机 Tailscale 组网访问入口（管理端 5173 / H5 5174 / 网关 8088）
 * 用法: node scripts/verify-tailscale-access.js
 * 依赖: 已安装并登录 Tailscale（scripts/setup-tailscale-access.bat）
 */
const { execFileSync } = require('node:child_process')
const fs = require('node:fs')
const http = require('node:http')

const CANDIDATES = [
  process.env.TAILSCALE_EXE,
  'C:\\Program Files\\Tailscale\\tailscale.exe',
  'C:\\Program Files (x86)\\Tailscale\\tailscale.exe',
  'tailscale'
].filter(Boolean)

function findTailscale() {
  for (const exe of CANDIDATES) {
    try {
      if (exe !== 'tailscale' && !fs.existsSync(exe)) continue
      execFileSync(exe, ['version'], { stdio: 'ignore', timeout: 5000 })
      return exe
    } catch {
      // try next candidate
    }
  }
  return null
}

function getTailscaleIp(exe) {
  try {
    const out = execFileSync(exe, ['ip', '-4'], { encoding: 'utf8', timeout: 5000 })
    const ip = out
      .split(/\r?\n/)
      .map((s) => s.trim())
      .find((s) => /^100\.\d+\.\d+\.\d+$/.test(s))
    return ip || null
  } catch {
    return null
  }
}

function probe(url) {
  return new Promise((resolve) => {
    const started = Date.now()
    const req = http.get(url, { timeout: 5000 }, (res) => {
      let body = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (body += c))
      res.on('end', () =>
        resolve({
          url,
          status: res.statusCode,
          ms: Date.now() - started,
          body: body.slice(0, 120).replace(/\s+/g, ' ')
        })
      )
    })
    req.on('timeout', () => req.destroy(new Error('timeout')))
    req.on('error', (err) => resolve({ url, status: 0, ms: Date.now() - started, error: err.message }))
  })
}

;(async () => {
  const exe = findTailscale()
  if (!exe) {
    console.log('[FAIL] 未找到 Tailscale 客户端。请以管理员身份运行 scripts\\setup-tailscale-access.bat')
    process.exit(1)
  }

  let status = ''
  try {
    status = execFileSync(exe, ['status'], { encoding: 'utf8', timeout: 8000 })
  } catch (e) {
    status = `${e.stdout || ''}${e.stderr || ''}`
  }

  const ip = getTailscaleIp(exe)
  if (!ip) {
    console.log('[FAIL] Tailscale 未登录或未获取到 100.x 地址。请运行: "%ProgramFiles%\\Tailscale\\tailscale.exe" up')
    console.log(status.split(/\r?\n/).slice(0, 3).join('\n'))
    process.exit(1)
  }

  console.log(`Tailscale 地址: ${ip}`)
  const checks = [
    ['管理端页面(5173)', `http://${ip}:5173/`],
    ['H5 页面(5174)', `http://${ip}:5174/`],
    ['管理端 Nginx 反代 /api', `http://${ip}:5173/api/v1/system/health`],
    ['网关直连健康检查(8088)', `http://${ip}:8088/api/v1/system/health`]
  ]

  let failed = 0
  for (const [name, url] of checks) {
    const r = await probe(url)
    const ok = r.status >= 200 && r.status < 400
    if (!ok) failed++
    console.log(`${ok ? '[PASS]' : '[FAIL]'} ${name}: ${r.status || r.error} ${r.ms}ms ${r.body || ''}`)
  }

  // 网关对未带令牌的业务接口返回 HTTP 200 + JSON code=401（鉴权未被绕过）
  const authProbe = await probe(`http://${ip}:8088/api/v1/system/info`)
  const authOk = authProbe.status === 200 && (authProbe.body || '').includes('"code":401')
  if (!authOk) failed++
  console.log(`${authOk ? '[PASS]' : '[FAIL]'} 未带令牌访问 /api/v1/system/info 仍被鉴权拦截: ${authProbe.status || authProbe.error} ${authProbe.body || ''}`)

  console.log(
    failed === 0
      ? '\n结果: 全部通过，tailnet 内可访问管理端与 H5，网关鉴权仍然生效。'
      : `\n结果: ${failed} 项失败。请检查容器端口绑定与 Windows 防火墙放行。`
  )
  process.exit(failed === 0 ? 0 : 1)
})()
