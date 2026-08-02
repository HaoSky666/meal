import http from 'node:http'
import { chromium } from 'playwright'

const port = Number(process.env.PORT || 3000)
const maxBodyBytes = 4096
const maxHtmlBytes = 2 * 1024 * 1024
const maxConcurrentPages = 2
let activePages = 0

const browser = await chromium.launch({ headless: true })

function validateRecipeUrl(value) {
  const url = new URL(typeof value === 'string' ? value.trim() : '')
  const validHost = url.hostname === 'xiachufang.com' || url.hostname === 'www.xiachufang.com'
  const validPath = /^\/recipe\/\d+\/?$/.test(url.pathname)
  if (url.protocol !== 'https:' || !validHost || !validPath || url.username || url.password || (url.port && url.port !== '443')) {
    throw new Error('仅支持下厨房菜谱详情链接')
  }
  return url
}

function isAllowedResource(value) {
  try {
    const url = new URL(value)
    if (url.protocol !== 'https:') return false
    return url.hostname === 'xiachufang.com'
      || url.hostname === 'www.xiachufang.com'
      || url.hostname.endsWith('.chuimg.com')
  } catch {
    return false
  }
}

async function readJson(req) {
  const chunks = []
  let size = 0
  for await (const chunk of req) {
    size += chunk.length
    if (size > maxBodyBytes) throw new Error('请求内容过大')
    chunks.push(chunk)
  }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'))
}

async function renderRecipe(sourceUrl) {
  const source = validateRecipeUrl(sourceUrl)
  const context = await browser.newContext({ locale: 'zh-CN', timezoneId: 'Asia/Shanghai' })
  const page = await context.newPage()
  try {
    await page.route('**/*', async (route) => {
      if (isAllowedResource(route.request().url())) await route.continue()
      else await route.abort()
    })
    const response = await page.goto(source.href, { waitUntil: 'domcontentloaded', timeout: 20000 })
    await page.waitForSelector('script[type="application/ld+json"], .steps', { timeout: 12000 }).catch(() => {})
    const finalUrl = validateRecipeUrl(page.url())
    const html = await page.content()
    if (Buffer.byteLength(html, 'utf8') > maxHtmlBytes) throw new Error('菜谱页面内容过大')
    return { html, finalUrl: finalUrl.href, status: response?.status() || 200 }
  } finally {
    await context.close()
  }
}

const server = http.createServer(async (req, res) => {
  res.setHeader('Content-Type', 'application/json; charset=utf-8')
  if (req.method === 'GET' && req.url === '/health') {
    res.end(JSON.stringify({ status: 'UP' }))
    return
  }
  if (req.method !== 'POST' || req.url !== '/render') {
    res.statusCode = 404
    res.end(JSON.stringify({ message: '接口不存在' }))
    return
  }
  if (activePages >= maxConcurrentPages) {
    res.statusCode = 503
    res.end(JSON.stringify({ message: '渲染服务繁忙，请稍后重试' }))
    return
  }
  activePages += 1
  try {
    const body = await readJson(req)
    const result = await renderRecipe(body.url)
    res.end(JSON.stringify(result))
  } catch (error) {
    res.statusCode = 502
    res.end(JSON.stringify({ message: error instanceof Error ? error.message : '页面渲染失败' }))
  } finally {
    activePages -= 1
  }
})

server.listen(port, '0.0.0.0')

async function shutdown() {
  server.close()
  await browser.close()
}

process.on('SIGTERM', shutdown)
process.on('SIGINT', shutdown)
