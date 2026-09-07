<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import axios from 'axios'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowUp, Bell, DataAnalysis, Delete, Dish, Edit, Files, Key, Link as LinkIcon, OfficeBuilding, Operation, Plus, Refresh, SwitchButton, UploadFilled, User } from '@element-plus/icons-vue'

type Row = Record<string, any>
type Session = { accessToken: string; refreshToken: string; user: Row }
const session = ref<Session | null>(JSON.parse(localStorage.getItem('meal-session') || 'null'))
const account = ref('admin')
const password = ref('admin123')
const loading = ref(false)
const active = ref('dashboard')
const data = ref<Row[]>([])
const secondary = ref<Row[]>([])
const tertiary = ref<Row[]>([])
const stores = ref<Row[]>([])
const workflowCategories = ref<Row[]>([])
const dashboard = ref<Row>({})
const storeId = ref('')
const workflowStoreId = ref('')
const workOrders = ref<Row[]>([])
const workStatus = ref('ACTIVE')
const api = axios.create({ baseURL: '/api' })
const dialog = ref('')
const editingId = ref('')
const saving = ref(false)
const form = reactive<Row>({})
const recipeDish = ref<Row | null>(null)
const recipeSteps = ref<Row[]>([])
const recipeDescription = ref('')
const recipeTips = ref('')
const recipeIngredients = ref<Row[]>([])
const recipeVersion = ref(0)
const recipeImportUrl = ref('')
const recipeImportTitle = ref('')
const recipeImportCoverUrl = ref('')
const syncRecipeCover = ref(true)
const importingRecipe = ref(false)
const uploading = ref('')

api.interceptors.request.use(config => {
  if (session.value) config.headers.Authorization = `Bearer ${session.value.accessToken}`
  return config
})
api.interceptors.response.use(response => response, async error => {
  if (error.response?.status !== 401 || !session.value || error.config.__retried) return Promise.reject(error)
  error.config.__retried = true
  const response = await axios.post('/api/auth/refresh', { refreshToken: session.value.refreshToken, deviceId: navigator.userAgent })
  session.value = response.data
  localStorage.setItem('meal-session', JSON.stringify(session.value))
  error.config.headers.Authorization = `Bearer ${session.value!.accessToken}`
  return axios(error.config)
})

const nav = [
  ['dashboard', '工作台', DataAnalysis], ['orders', '订单中心', Files], ['catalog', '菜单管理', Dish],
  ['stores', '店铺管理', OfficeBuilding], ['workflows', '流程配置', Operation], ['organization', '组织权限', User], ['operations', '系统运维', Bell]
] as const
const title = computed(() => nav.find(item => item[0] === active.value)?.[1] || '')

async function login() {
  loading.value = true
  try {
    const response = await axios.post('/api/auth/login', { account: account.value, password: password.value, deviceId: navigator.userAgent })
    session.value = response.data
    localStorage.setItem('meal-session', JSON.stringify(response.data))
    await load()
  } finally { loading.value = false }
}

async function logout() {
  if (session.value) await api.post('/auth/logout', { refreshToken: session.value.refreshToken }).catch(() => undefined)
  session.value = null
  localStorage.removeItem('meal-session')
}

async function load() {
  if (!session.value) return
  loading.value = true
  try {
    data.value = []; secondary.value = []; tertiary.value = []
    if (active.value === 'dashboard') dashboard.value = (await api.get('/admin/dashboard')).data
    if (['orders', 'catalog', 'stores', 'workflows', 'organization'].includes(active.value)) stores.value = (await api.get('/admin/stores')).data
    if (active.value === 'orders') { data.value = (await api.get('/admin/orders')).data; workOrders.value = (await api.get('/admin/work-orders')).data }
    if (active.value === 'stores') data.value = stores.value
    if (active.value === 'catalog') {
      storeId.value = stores.value.some(item => item.id === storeId.value) ? storeId.value : (stores.value[0]?.id || '')
      data.value = storeId.value ? (await api.get(`/admin/stores/${storeId.value}/menu`)).data : []
      secondary.value = (await api.get('/admin/categories')).data
    }
    if (active.value === 'workflows') {
      data.value = (await api.get('/admin/workflows')).data
      secondary.value = (await api.get('/admin/handling-groups')).data
      tertiary.value = (await api.get('/admin/users')).data
      workflowCategories.value = (await api.get('/admin/categories')).data
      workflowStoreId.value = stores.value.some(item => item.id === workflowStoreId.value) ? workflowStoreId.value : (stores.value[0]?.id || '')
    }
    if (active.value === 'organization') {
      data.value = (await api.get('/admin/users')).data
      secondary.value = (await api.get('/admin/roles')).data
      tertiary.value = (await api.get('/admin/handling-groups')).data
    }
    if (active.value === 'operations') {
      data.value = (await api.get('/admin/outbox')).data
      secondary.value = (await api.get('/admin/notification-logs')).data
    }
  } finally { loading.value = false }
}

function openDialog(type: string, row?: Row) {
  dialog.value = type
  editingId.value = row?.id || ''
  Object.keys(form).forEach(key => delete form[key])
  if (type === 'store') Object.assign(form, { name: row?.name || '', status: row?.status || 'OPEN', contact: row?.contact || '', pickupNote: row?.pickupNote || '', timezone: row?.timezone || 'Asia/Shanghai', start: row?.businessHours?.start || '06:00', end: row?.businessHours?.end || '23:00' })
  if (type === 'category') Object.assign(form, { name: row?.name || '', sortNo: row?.sortNo ?? secondary.value.length * 10 + 10, status: row?.status || 'ACTIVE' })
  if (type === 'dish') Object.assign(form, { name: row?.name || '', categoryId: row?.categoryId || secondary.value[0]?.id, skuName: row?.skuName || '标准份', price: row?.price || 0, description: row?.description || '', imageUrl: row?.imageUrl || '', status: row?.status || 'ON_SALE' })
  if (type === 'group') Object.assign(form, { name: row?.name || '', storeId: row?.store_id || workflowStoreId.value || stores.value[0]?.id, terminalTypes: row?.terminal_types || ['ANDROID_B', 'PC'], memberIds: row?.member_ids || [] })
  if (type === 'workflow') {
    const selectedStoreId = row?.store_id || workflowStoreId.value || stores.value[0]?.id
    const groupId = row?.rules?.groupId || secondary.value.find(item => item.store_id === selectedStoreId)?.id
    const groupCandidates = tertiary.value.filter(item => item.user_type === 'MERCHANT' && item.status === 'ACTIVE' && item.group_ids?.includes(groupId)).map(item => item.id)
    Object.assign(form, { name: row?.name || '', storeId: selectedStoreId, priority: row?.priority ?? 10, groupId, categoryId: row?.rules?.categoryId || '', isDefault: row?.rules?.default || false, candidateUserIds: row?.rules?.candidateUserIds?.length ? row.rules.candidateUserIds : groupCandidates })
  }
  if (type === 'user') Object.assign(form, { account: row?.account || '', name: row?.name || '', password: '', mobile: row?.mobile || '', userType: row?.user_type || 'MERCHANT', roleId: row?.role_id || secondary.value[0]?.id, status: row?.status || 'ACTIVE', storeIds: row?.store_ids || [], groupIds: row?.group_ids || [] })
}

async function saveEntity() {
  if (!String(form.name || '').trim()) return ElMessage.warning('请填写名称')
  const type = dialog.value
  saving.value = true
  try {
    const update = Boolean(editingId.value)
    if (type === 'store') await api[update ? 'put' : 'post'](update ? `/admin/stores/${editingId.value}` : '/admin/stores', { ...form, businessHours: { start: form.start, end: form.end } })
    if (type === 'category') await api[update ? 'put' : 'post'](update ? `/admin/categories/${editingId.value}` : '/admin/categories', { ...form, displayPeriods: [] })
    if (type === 'dish') await api[update ? 'put' : 'post'](update ? `/admin/dishes/${editingId.value}` : '/admin/dishes', { ...form, storeId: storeId.value, price: Number(form.price), imageUrl: form.imageUrl || '', status: form.status || 'ON_SALE', spec: {}, steps: [{ title: '标准制作', instruction: '按照门店标准完成制作。', durationSeconds: 300 }] })
    if (type === 'group') await api[update ? 'put' : 'post'](update ? `/admin/handling-groups/${editingId.value}` : '/admin/handling-groups', form)
    if (type === 'workflow') {
      if (!form.categoryId && !form.isDefault) throw new Error('请选择适用分类，或将规则设为默认兜底规则')
      if (!form.candidateUserIds?.length) throw new Error('请至少选择一名候选接单人')
      await api[update ? 'put' : 'post'](update ? `/admin/workflows/${editingId.value}` : '/admin/workflows', { ...form, categoryId: form.categoryId || null, isDefault: form.categoryId ? false : form.isDefault, orderTypes: ['DINE_IN', 'PICKUP'], minAmount: 0, maxAmount: 2147483647, candidateUserIds: form.candidateUserIds })
    }
    if (type === 'user') { if (!update && !form.password) throw new Error('请填写初始密码'); await api[update ? 'put' : 'post'](update ? `/admin/users/${editingId.value}` : '/admin/users', form) }
    dialog.value = ''
    ElMessage.success('保存成功')
    await load()
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '保存失败')
  } finally {
    saving.value = false
  }
}

const statusLabels: Row = { OPEN:'营业中', CLOSED:'已停业', ACTIVE:'启用', DISABLED:'停用', ON_SALE:'在售', OFF_SALE:'已下架', AVAILABLE:'有货', SOLD_OUT:'已售罄', PENDING_ACCEPTANCE:'待接单', PENDING:'待接单', PROCESSING:'处理中', COMPLETED:'已完成', CANCELED:'已取消', EXCEPTION:'异常', DINE_IN:'堂食', PICKUP:'到店自取', PUBLISHED:'已发布' }
function label(value: string) { return statusLabels[value] || value || '-' }
const visibleWorks = computed(() => workStatus.value === 'ACTIVE' ? workOrders.value.filter(item => ['PENDING','PROCESSING','EXCEPTION'].includes(item.status)) : workStatus.value === 'ALL' ? workOrders.value : workOrders.value.filter(item => item.status === workStatus.value))
const filteredWorkflows = computed(() => data.value.filter(item => !workflowStoreId.value || item.store_id === workflowStoreId.value))
const filteredWorkflowGroups = computed(() => secondary.value.filter(item => !workflowStoreId.value || item.store_id === workflowStoreId.value))
async function changeDishState(row: Row, field: 'sale' | 'stock') {
  const payload = { storeId: storeId.value, saleStatus: field === 'sale' ? (row.saleStatus === 'ON_SALE' ? 'OFF_SALE' : 'ON_SALE') : row.saleStatus, inventoryStatus: field === 'stock' ? (row.inventoryStatus === 'AVAILABLE' ? 'SOLD_OUT' : 'AVAILABLE') : row.inventoryStatus }
  try { await api.post(`/admin/dishes/${row.id}/sale-status`, payload); ElMessage.success('状态已更新'); await load() } catch (error: any) { ElMessage.error(error.response?.data?.message || '操作失败') }
}
async function workAction(row: Row, action: 'accept' | 'complete') {
  try { await ElMessageBox.confirm(action === 'accept' ? '确认接收这张工单？' : '确认已经制作并出餐？', '操作确认'); await api.post(`/admin/work-orders/${row.id}/${action}`, { version: row.version }); ElMessage.success(action === 'accept' ? '接单成功' : '工单已完成'); await load() } catch (error: any) { if (error !== 'cancel') ElMessage.error(error.response?.data?.message || error.message || '操作失败') }
}
async function resetUserPassword(row: Row) {
  try {
    const { value } = await ElMessageBox.prompt(`为用户「${row.name}（${row.account}）」设置新密码，重置后该账号的现有登录会话将全部失效。`, '重置密码', {
      inputPlaceholder: '8-64位，须同时包含字母和数字',
      inputPattern: /^(?=.*[A-Za-z])(?=.*[0-9]).{8,64}$/,
      inputErrorMessage: '密码长度必须为8至64位且同时包含字母和数字',
      type: 'warning'
    })
    await api.post(`/admin/users/${row.id}/reset-password`, { password: value })
    ElMessage.success('密码已重置，该账号的登录会话已全部失效')
  } catch (error: any) { if (error !== 'cancel') ElMessage.error(error.response?.data?.message || error.message || '操作失败') }
}
async function deleteEntity(type: 'store' | 'category' | 'dish' | 'group' | 'workflow' | 'user', row: Row) {
  const config: Row = {
    store: { title: '删除店铺', endpoint: `/admin/stores/${row.id}`, text: `确认删除店铺“${row.name}”？历史订单仍会保留。` },
    category: { title: '删除分类', endpoint: `/admin/categories/${row.id}`, text: `确认删除分类“${row.name}”？该分类下的菜品也会从所有门店菜单隐藏。` },
    dish: { title: '删除菜品', endpoint: `/admin/dishes/${row.id}`, text: `确认删除菜品“${row.name}”？历史订单中的菜品快照仍会保留。` },
    group: { title: '删除处理组', endpoint: `/admin/handling-groups/${row.id}`, text: `确认删除处理组“${row.name}”？仍被规则使用时系统会阻止删除。` },
    workflow: { title: '删除规则', endpoint: `/admin/workflows/${row.id}`, text: `确认删除规则“${row.name}”？新订单将不再使用该规则。` },
    user: { title: '删除用户', endpoint: `/admin/users/${row.id}`, text: `确认删除用户“${row.name}”？该账号将立即失效。` }
  }
  const item = config[type]
  try {
    await ElMessageBox.confirm(item.text, item.title, { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' })
    await api.delete(item.endpoint)
    ElMessage.success('删除成功')
    await load()
  } catch (error: any) { if (error !== 'cancel') ElMessage.error(error.response?.data?.message || error.message || '删除失败') }
}
async function openRecipe(row: Row) {
  saving.value = true
  try {
    const content = (await api.get(`/admin/dishes/${row.id}/recipe-content`)).data
    const steps = content.steps || []
    recipeDish.value = row
    recipeVersion.value = content.versionNo || steps[0]?.versionNo || 0
    recipeDescription.value = content.description || ''
    recipeTips.value = content.tips || ''
    recipeIngredients.value = (content.ingredients || []).map((item: Row) => ({ name: item.name || '', amount: item.amount || '' }))
    recipeImportUrl.value = ''
    recipeImportTitle.value = ''
    recipeImportCoverUrl.value = ''
    syncRecipeCover.value = true
    recipeSteps.value = steps.length ? steps.map((step: Row) => ({ title: step.title, instruction: step.instruction, durationMinutes: Math.max(1, Math.ceil(step.durationSeconds / 60)), mediaUrl: step.mediaUrl || '' })) : [{ title: '', instruction: '', durationMinutes: 5, mediaUrl: '' }]
    editingId.value = row.id
    dialog.value = 'recipe'
  } catch (error: any) { ElMessage.error(error.response?.data?.message || '制作步骤加载失败') }
  finally { saving.value = false }
}
async function importRecipe() {
  const url = recipeImportUrl.value.trim()
  if (!/^https:\/\/(?:www\.)?xiachufang\.com\/recipe\/\d+\/?$/i.test(url)) return ElMessage.warning('请输入正确的下厨房菜谱链接')
  try {
    await ElMessageBox.confirm('导入后将替换当前编辑区中的制作步骤，尚未发布前可以继续修改。', '确认导入', { confirmButtonText: '开始导入', cancelButtonText: '取消', type: 'warning' })
    importingRecipe.value = true
    const response = await api.post(`/admin/dishes/${editingId.value}/recipe-import`, { url })
    const steps = response.data.steps || []
    if (!steps.length) return ElMessage.warning('该链接没有可导入的制作步骤')
    recipeSteps.value = steps.map((step: Row) => ({ title: step.title || '', instruction: step.instruction || '', durationMinutes: Math.max(1, Math.ceil(Number(step.durationSeconds || 300) / 60)), mediaUrl: step.mediaUrl || '' }))
    recipeDescription.value = response.data.description || ''
    recipeTips.value = response.data.tips || ''
    recipeIngredients.value = (response.data.ingredients || []).map((item: Row) => ({ name: item.name || '', amount: item.amount || '' }))
    recipeImportTitle.value = response.data.title || ''
    recipeImportCoverUrl.value = response.data.coverImageUrl || ''
    const imageCount = Number(response.data.downloadedImageCount || 0)
    const failedImageCount = Number(response.data.failedImageCount || 0)
    if (failedImageCount > 0) ElMessage.warning(`已导入 ${steps.length} 个步骤，保存 ${imageCount} 张图片，另有 ${failedImageCount} 张图片下载失败`)
    else ElMessage.success(`已导入“${recipeImportTitle.value || '外部菜谱'}”的 ${steps.length} 个步骤和 ${imageCount} 张图片`)
  } catch (error: any) { if (error !== 'cancel') ElMessage.error(error.response?.data?.message || error.message || '菜谱导入失败') }
  finally { importingRecipe.value = false }
}
function addRecipeStep() { recipeSteps.value.push({ title: '', instruction: '', durationMinutes: 5, mediaUrl: '' }) }
function addRecipeIngredient() { recipeIngredients.value.push({ name: '', amount: '' }) }
function removeRecipeIngredient(index: number) { recipeIngredients.value.splice(index, 1) }
function removeRecipeStep(index: number) {
  if (recipeSteps.value.length === 1) return ElMessage.warning('至少保留一个制作步骤')
  recipeSteps.value.splice(index, 1)
}
function moveRecipeStep(index: number, offset: number) {
  const target = index + offset
  if (target < 0 || target >= recipeSteps.value.length) return
  const [step] = recipeSteps.value.splice(index, 1)
  recipeSteps.value.splice(target, 0, step)
}
async function publishRecipe() {
  if (recipeSteps.value.some(step => !String(step.title || '').trim() || !String(step.instruction || '').trim())) return ElMessage.warning('请填写每一步的名称和操作说明')
  if (recipeIngredients.value.some(item => !String(item.name || '').trim() && String(item.amount || '').trim())) return ElMessage.warning('请填写用料名称')
  saving.value = true
  try {
    const steps = recipeSteps.value.map(step => ({ title: String(step.title).trim(), instruction: String(step.instruction).trim(), durationSeconds: Math.max(60, Number(step.durationMinutes || 1) * 60), mediaUrl: String(step.mediaUrl || '').trim() }))
    const ingredients = recipeIngredients.value.filter(item => String(item.name || '').trim()).map(item => ({ name: String(item.name).trim(), amount: String(item.amount || '').trim() }))
    await api.put(`/admin/dishes/${editingId.value}/recipe-draft`, { description: recipeDescription.value.trim(), tips: recipeTips.value.trim(), ingredients, steps })
    const response = await api.post(`/admin/dishes/${editingId.value}/recipe-publish`, { coverImageUrl: syncRecipeCover.value ? recipeImportCoverUrl.value : '' })
    recipeVersion.value = response.data.version
    dialog.value = ''
    await load()
    ElMessage.success(`制作步骤第 ${response.data.version} 版已发布${response.data.coverImageUrl ? '，菜品封面已同步' : ''}`)
  } catch (error: any) { ElMessage.error(error.response?.data?.message || error.message || '制作步骤发布失败') }
  finally { saving.value = false }
}
async function uploadAsset(options: any, key: string, acceptVideo: boolean, assign: (url: string) => void) {
  const file = options.file as File
  const allowed = acceptVideo ? ['image/jpeg', 'image/png', 'image/webp', 'video/mp4'] : ['image/jpeg', 'image/png', 'image/webp']
  if (!allowed.includes(file.type)) { const error = new Error(acceptVideo ? '仅支持 JPG、PNG、WebP 或 MP4 文件' : '仅支持 JPG、PNG 或 WebP 图片'); options.onError(error); return ElMessage.warning(error.message) }
  if (file.size <= 0 || file.size > 10 * 1024 * 1024) { const error = new Error('文件大小必须在 10MB 以内'); options.onError(error); return ElMessage.warning(error.message) }
  uploading.value = key
  try {
    const body = new FormData(); body.append('file', file)
    const response = await api.post('/admin/assets', body, { headers: { 'Content-Type': 'multipart/form-data' } })
    assign(response.data.url)
    options.onSuccess(response.data)
    ElMessage.success('上传成功')
  } catch (error: any) { options.onError(error); ElMessage.error(error.response?.data?.message || '上传失败') }
  finally { uploading.value = '' }
}
function uploadDishImage(options: any) { return uploadAsset(options, 'dish', false, url => { form.imageUrl = url }) }
function uploadStepMedia(options: any, index: number) { return uploadAsset(options, `step-${index}`, true, url => { recipeSteps.value[index].mediaUrl = url }) }
function isVideo(value: string) { return /\.mp4(?:$|\?)/i.test(value || '') }
function workflowGroupChanged(groupId: string) {
  form.candidateUserIds = tertiary.value.filter(item => item.user_type === 'MERCHANT' && item.status === 'ACTIVE' && item.group_ids?.includes(groupId)).map(item => item.id)
}
function workflowStoreChanged(value: string) {
  const group = secondary.value.find(item => item.store_id === value)
  form.groupId = group?.id || ''
  workflowGroupChanged(form.groupId)
}
function groupStoreChanged() { form.memberIds = [] }
function categoryName(id: string) { return workflowCategories.value.find(item => item.id === id)?.name || '全部分类' }
function groupName(id: string) { return secondary.value.find(item => item.id === id)?.name || '-' }
function candidateNames(ids: string[] = []) { return tertiary.value.filter(item => ids.includes(item.id)).map(item => item.name).join('、') || '-' }

function money(cents: number) { return `¥${((cents || 0) / 100).toFixed(2)}` }
function time(value: string) { return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '-' }
function selectNav(value: string) { active.value = value }
watch(active, load)
onMounted(() => { if (session.value) load() })
</script>

<template>
  <main v-if="!session" class="login-page">
    <section class="login-panel">
      <div class="brand-mark">HS</div>
      <p class="eyebrow">昊食餐饮运营系统</p>
      <h1>进入经营工作区</h1>
      <el-form label-position="top" @submit.prevent="login">
        <el-form-item label="账号"><el-input v-model="account" size="large" autocomplete="username" /></el-form-item>
        <el-form-item label="密码"><el-input v-model="password" size="large" type="password" show-password autocomplete="current-password" /></el-form-item>
        <el-button native-type="submit" type="primary" size="large" :loading="loading">登录</el-button>
      </el-form>
      <p class="login-note">演示管理员：admin / admin123</p>
    </section>
    <aside class="login-visual"><div><strong>订单、流程与履约</strong><span>从同一套事实数据出发。</span></div></aside>
  </main>

  <el-container v-else class="app-shell">
    <el-header class="topbar">
      <div class="brand"><span class="brand-mark small">HS</span><strong>昊食点餐</strong></div>
      <div class="header-actions"><el-tag type="success" effect="plain">服务在线</el-tag><span>{{ session.user.name }}</span><el-button :icon="SwitchButton" circle title="退出" @click="logout" /></div>
    </el-header>
    <el-container>
      <el-aside width="216px" class="sidebar">
        <el-menu :default-active="active" @select="selectNav">
          <el-menu-item v-for="item in nav" :key="item[0]" :index="item[0]"><el-icon><component :is="item[2]" /></el-icon><span>{{ item[1] }}</span></el-menu-item>
        </el-menu>
      </el-aside>
      <el-main class="workspace" v-loading="loading">
        <header class="page-head"><div><p class="eyebrow">经营管理</p><h2>{{ title }}</h2></div><div class="head-actions"><el-button v-if="active === 'stores'" type="primary" @click="openDialog('store')">新增店铺</el-button><el-button v-if="active === 'catalog'" @click="openDialog('category')">新增分类</el-button><el-button v-if="active === 'catalog'" type="primary" @click="openDialog('dish')">新增菜品</el-button><el-button v-if="active === 'workflows'" @click="openDialog('group')">新增处理组</el-button><el-button v-if="active === 'workflows'" type="primary" @click="openDialog('workflow')">发布规则</el-button><el-button v-if="active === 'organization'" type="primary" @click="openDialog('user')">新增用户</el-button><el-button :icon="Refresh" circle title="刷新" @click="load" /></div></header>

        <template v-if="active === 'dashboard'">
          <section class="metrics">
            <div><span>待接单</span><strong>{{ dashboard.orders?.PENDING_ACCEPTANCE || 0 }}</strong></div>
            <div><span>处理中</span><strong>{{ dashboard.orders?.PROCESSING || 0 }}</strong></div>
            <div><span>已完成</span><strong>{{ dashboard.orders?.COMPLETED || 0 }}</strong></div>
            <div><span>异常工单</span><strong>{{ dashboard.workOrders?.EXCEPTION || 0 }}</strong></div>
          </section>
          <section class="band"><h3>系统运行</h3><el-descriptions :column="3" border><el-descriptions-item label="活跃会话">{{ dashboard.activeSessions || 0 }}</el-descriptions-item><el-descriptions-item label="审计记录">{{ dashboard.auditCount || 0 }}</el-descriptions-item><el-descriptions-item label="死信事件">{{ dashboard.outbox?.DEAD || 0 }}</el-descriptions-item></el-descriptions></section>
        </template>

        <template v-if="active === 'orders'">
          <section><h3>顾客订单</h3><el-table :data="data" stripe><el-table-column prop="order_no" label="订单号" min-width="190" /><el-table-column prop="store_name" label="店铺" min-width="140" /><el-table-column prop="customer_name" label="顾客" width="110" /><el-table-column label="类型" width="110"><template #default="scope">{{ label(scope.row.order_type) }}</template></el-table-column><el-table-column label="金额" width="110"><template #default="scope">{{ money(scope.row.total_amount) }}</template></el-table-column><el-table-column label="状态" width="110"><template #default="scope"><el-tag>{{ label(scope.row.status) }}</el-tag></template></el-table-column><el-table-column label="下单时间" width="180"><template #default="scope">{{ time(scope.row.created_at) }}</template></el-table-column><el-table-column prop="note" label="备注" min-width="160" /></el-table></section>
          <section class="band"><div class="section-head"><h3>出餐工单</h3><el-segmented v-model="workStatus" :options="[{label:'待处理',value:'ACTIVE'},{label:'已完成',value:'COMPLETED'},{label:'全部',value:'ALL'}]" /></div><el-table :data="visibleWorks" stripe><el-table-column prop="order_no" label="订单号" min-width="190" /><el-table-column prop="store_name" label="店铺" min-width="140" /><el-table-column prop="group_name" label="处理组" width="120" /><el-table-column label="菜品" min-width="210"><template #default="scope">{{ scope.row.items?.map((item: Row) => `${item.snapshot.dishName} × ${item.quantity}`).join('、') }}</template></el-table-column><el-table-column label="状态" width="110"><template #default="scope">{{ label(scope.row.status) }}</template></el-table-column><el-table-column prop="assignee_name" label="处理人" width="110" /><el-table-column label="操作" width="150" fixed="right"><template #default="scope"><el-button v-if="scope.row.status === 'PENDING'" type="primary" size="small" @click="workAction(scope.row, 'accept')">接单</el-button><el-button v-if="scope.row.status === 'PROCESSING' && scope.row.assignee_id === session?.user?.userId" type="success" size="small" @click="workAction(scope.row, 'complete')">处理完成</el-button></template></el-table-column></el-table></section>
        </template>

        <template v-if="active === 'catalog'">
          <div class="toolbar"><el-select v-model="storeId" placeholder="选择店铺" style="width:220px" @change="load"><el-option v-for="store in stores" :key="store.id" :label="store.name" :value="store.id" /></el-select><span>分类 {{ secondary.length }} 个，SKU {{ data.length }} 个</span></div>
          <el-table :data="data" stripe><el-table-column label="图片" width="76"><template #default="scope"><el-image v-if="scope.row.imageUrl" :src="scope.row.imageUrl" fit="cover" class="dish-thumb" :preview-src-list="[scope.row.imageUrl]" preview-teleported /><span v-else class="empty-image">无</span></template></el-table-column><el-table-column prop="categoryName" label="分类" width="110" /><el-table-column prop="name" label="菜品" min-width="160" /><el-table-column prop="skuName" label="规格" width="110" /><el-table-column label="售价" width="100"><template #default="scope">{{ money(scope.row.price) }}</template></el-table-column><el-table-column label="销售状态" width="110"><template #default="scope">{{ label(scope.row.saleStatus) }}</template></el-table-column><el-table-column label="库存状态" width="110"><template #default="scope">{{ label(scope.row.inventoryStatus) }}</template></el-table-column><el-table-column prop="description" label="描述" min-width="180" /><el-table-column label="操作" width="390" fixed="right"><template #default="scope"><el-button :icon="Edit" circle title="编辑菜品" @click="openDialog('dish', scope.row)" /><el-button :icon="Delete" circle type="danger" plain title="删除" @click="deleteEntity('dish', scope.row)" /><el-button size="small" type="primary" plain @click="openRecipe(scope.row)">制作步骤</el-button><el-button size="small" @click="changeDishState(scope.row, 'sale')">{{ scope.row.saleStatus === 'ON_SALE' ? '下架' : '上架' }}</el-button><el-button size="small" @click="changeDishState(scope.row, 'stock')">{{ scope.row.inventoryStatus === 'AVAILABLE' ? '售罄' : '恢复' }}</el-button></template></el-table-column></el-table>
          <section class="band"><h3>分类维护</h3><el-table :data="secondary"><el-table-column prop="name" label="分类" /><el-table-column prop="sortNo" label="排序" width="100" /><el-table-column label="状态" width="100"><template #default="scope">{{ label(scope.row.status) }}</template></el-table-column><el-table-column label="操作" width="130"><template #default="scope"><el-button :icon="Edit" circle title="编辑" @click="openDialog('category', scope.row)" /><el-button :icon="Delete" circle type="danger" plain title="删除" @click="deleteEntity('category', scope.row)" /></template></el-table-column></el-table></section>
        </template>

        <el-table v-if="active === 'stores'" :data="data" stripe><el-table-column prop="name" label="店铺" min-width="180" /><el-table-column label="营业状态" width="120"><template #default="scope">{{ label(scope.row.status) }}</template></el-table-column><el-table-column prop="contact" label="联系方式" width="170" /><el-table-column label="营业时间" width="150"><template #default="scope">{{ scope.row.businessHours?.start }} - {{ scope.row.businessHours?.end }}</template></el-table-column><el-table-column prop="pickupNote" label="取餐说明" min-width="220" /><el-table-column label="操作" width="130"><template #default="scope"><el-button :icon="Edit" circle title="编辑" @click="openDialog('store', scope.row)" /><el-button :icon="Delete" circle type="danger" plain title="删除" @click="deleteEntity('store', scope.row)" /></template></el-table-column></el-table>

        <template v-if="active === 'workflows'">
          <div class="toolbar"><el-select v-model="workflowStoreId" placeholder="选择店铺" style="width:240px"><el-option v-for="store in stores" :key="store.id" :label="store.name" :value="store.id" /></el-select><span>路由 {{ filteredWorkflows.length }} 条，处理组 {{ filteredWorkflowGroups.length }} 个</span></div>
          <section class="band compact-band"><h3>已发布路由</h3><el-table :data="filteredWorkflows"><el-table-column prop="name" label="规则" min-width="170" /><el-table-column label="适用分类" width="120"><template #default="scope"><el-tag :type="scope.row.rules?.categoryId ? 'primary' : 'info'">{{ scope.row.rules?.categoryId ? categoryName(scope.row.rules.categoryId) : '默认兜底' }}</el-tag></template></el-table-column><el-table-column label="处理组" width="120"><template #default="scope">{{ groupName(scope.row.rules?.groupId) }}</template></el-table-column><el-table-column label="候选接单人" min-width="160"><template #default="scope">{{ candidateNames(scope.row.rules?.candidateUserIds) }}</template></el-table-column><el-table-column prop="current_version" label="版本" width="75" /><el-table-column prop="priority" label="优先级" width="85" /><el-table-column label="操作" width="130"><template #default="scope"><el-button :icon="Edit" circle title="发布新版本" @click="openDialog('workflow', scope.row)" /><el-button :icon="Delete" circle type="danger" plain title="删除" @click="deleteEntity('workflow', scope.row)" /></template></el-table-column></el-table></section>
          <section class="band"><h3>处理组</h3><el-table :data="filteredWorkflowGroups"><el-table-column prop="name" label="处理组" min-width="150" /><el-table-column label="组内成员" min-width="220"><template #default="scope">{{ candidateNames(scope.row.member_ids) }}</template></el-table-column><el-table-column prop="terminal_types" label="允许终端"><template #default="scope">{{ scope.row.terminal_types?.join(' / ') }}</template></el-table-column><el-table-column label="操作" width="130"><template #default="scope"><el-button :icon="Edit" circle title="编辑" @click="openDialog('group', scope.row)" /><el-button :icon="Delete" circle type="danger" plain title="删除" @click="deleteEntity('group', scope.row)" /></template></el-table-column></el-table></section>
        </template>

        <template v-if="active === 'organization'">
          <section class="band"><h3>用户</h3><el-table :data="data"><el-table-column prop="account" label="账号" /><el-table-column prop="name" label="姓名" /><el-table-column prop="user_type" label="类型" /><el-table-column prop="role_name" label="角色" /><el-table-column prop="data_scope" label="数据范围" /><el-table-column label="状态"><template #default="scope">{{ label(scope.row.status) }}</template></el-table-column><el-table-column label="操作" width="165"><template #default="scope"><el-button :icon="Edit" circle title="编辑" @click="openDialog('user', scope.row)" /><el-button :icon="Key" circle title="重置密码" @click="resetUserPassword(scope.row)" /><el-button :icon="Delete" circle type="danger" plain title="删除" :disabled="scope.row.id === session?.user?.userId" @click="deleteEntity('user', scope.row)" /></template></el-table-column></el-table></section>
          <section class="band"><h3>角色权限</h3><el-table :data="secondary"><el-table-column prop="name" label="角色" width="160" /><el-table-column prop="data_scope" label="范围" width="120" /><el-table-column label="权限"><template #default="scope"><el-tag v-for="permission in scope.row.permissions" :key="permission" class="permission">{{ permission }}</el-tag></template></el-table-column></el-table></section>
        </template>

        <template v-if="active === 'operations'">
          <section class="band"><h3>Outbox 事件</h3><el-table :data="data" height="340"><el-table-column prop="event_type" label="事件" min-width="200" /><el-table-column prop="status" label="状态" width="130" /><el-table-column prop="retry_count" label="重试" width="90" /><el-table-column label="创建时间" width="190"><template #default="scope">{{ time(scope.row.created_at) }}</template></el-table-column></el-table></section>
          <section class="band"><h3>通知投递</h3><el-table :data="secondary"><el-table-column prop="channel" label="通道" /><el-table-column prop="status" label="状态" /><el-table-column prop="retry_count" label="重试" /><el-table-column prop="error_message" label="错误" /></el-table></section>
        </template>
      </el-main>
    </el-container>
    <el-dialog :model-value="Boolean(dialog)" @update:model-value="(visible: boolean) => { if (!visible) dialog = '' }" :title="dialog === 'recipe' ? `${recipeDish?.name || ''} · 制作步骤` : `${editingId ? '编辑' : '新增'}${({store:'店铺',category:'分类',dish:'菜品',group:'处理组',workflow:'路由规则',user:'用户'} as Row)[dialog] || ''}`" :width="dialog === 'recipe' ? 'min(820px, 96vw)' : 'min(560px, 92vw)'">
      <el-form label-position="top">
        <template v-if="dialog === 'recipe'">
          <div class="recipe-head"><div><strong>当前发布版本：V{{ recipeVersion || 0 }}</strong><p>调整顺序后保存，将发布为新版本。</p></div><el-button :icon="Plus" @click="addRecipeStep">新增步骤</el-button></div>
          <div class="recipe-import"><el-input v-model="recipeImportUrl" clearable placeholder="https://www.xiachufang.com/recipe/数字/"><template #prefix><el-icon><LinkIcon /></el-icon></template></el-input><el-button type="primary" plain :loading="importingRecipe" @click="importRecipe">从链接导入</el-button><span v-if="recipeImportTitle">已导入：{{ recipeImportTitle }}</span></div>
          <div v-if="recipeImportCoverUrl" class="recipe-cover-import"><img :src="recipeImportCoverUrl" alt="导入的菜谱封面" /><div><strong>菜谱封面已保存到 MinIO</strong><el-checkbox v-model="syncRecipeCover">发布步骤时同步为菜品封面</el-checkbox></div></div>
          <section class="recipe-meta"><el-form-item label="菜谱描述"><el-input v-model="recipeDescription" type="textarea" :rows="4" maxlength="3000" show-word-limit placeholder="补充成品特点、口味和制作提示" /></el-form-item><div class="ingredient-heading"><strong>用料</strong><el-button :icon="Plus" text type="primary" @click="addRecipeIngredient">添加用料</el-button></div><div class="ingredient-table"><div class="ingredient-row ingredient-header"><span>用料名称</span><span>用量</span><span></span></div><div v-for="(ingredient, index) in recipeIngredients" :key="index" class="ingredient-row"><el-input v-model="ingredient.name" placeholder="例如：青椒" /><el-input v-model="ingredient.amount" placeholder="例如：5 个" /><el-button :icon="Delete" circle text type="danger" title="删除用料" @click="removeRecipeIngredient(index)" /></div><div v-if="!recipeIngredients.length" class="ingredient-empty">暂无用料，点击右上角添加</div></div></section>
          <section class="recipe-tips"><el-form-item label="小贴士"><el-input v-model="recipeTips" type="textarea" :rows="5" maxlength="5000" show-word-limit placeholder="补充火候、失败原因和保存方式" /></el-form-item></section>
          <div class="step-section-title">制作步骤</div>
          <div class="recipe-list">
            <section v-for="(step, index) in recipeSteps" :key="index" class="recipe-step">
              <div class="recipe-order"><strong>{{ index + 1 }}</strong><el-button-group><el-button :icon="ArrowUp" :disabled="index === 0" title="上移" @click="moveRecipeStep(index, -1)" /><el-button :icon="ArrowDown" :disabled="index === recipeSteps.length - 1" title="下移" @click="moveRecipeStep(index, 1)" /><el-button :icon="Delete" type="danger" plain title="删除步骤" @click="removeRecipeStep(index)" /></el-button-group></div>
              <el-form-item label="步骤名称"><el-input v-model="step.title" placeholder="例如：食材预处理" maxlength="120" /></el-form-item>
              <el-form-item label="操作说明"><el-input v-model="step.instruction" type="textarea" :rows="3" placeholder="说明用量、火候和操作标准" maxlength="1000" show-word-limit /></el-form-item>
              <div class="recipe-fields"><el-form-item label="参考用时（分钟）"><el-input-number v-model="step.durationMinutes" :min="1" :max="240" /></el-form-item><el-form-item label="步骤图片或视频（选填）"><div class="asset-field"><img v-if="step.mediaUrl && !isVideo(step.mediaUrl)" :src="step.mediaUrl" class="asset-preview compact" alt="步骤图片" /><video v-if="step.mediaUrl && isVideo(step.mediaUrl)" :src="step.mediaUrl" class="asset-preview compact" controls /><el-upload :show-file-list="false" accept="image/jpeg,image/png,image/webp,video/mp4" :http-request="(options: any) => uploadStepMedia(options, index)" :disabled="Boolean(uploading)"><el-button :icon="UploadFilled" :loading="uploading === `step-${index}`">{{ step.mediaUrl ? '替换文件' : '上传图片或视频' }}</el-button></el-upload><el-button v-if="step.mediaUrl" type="danger" plain @click="step.mediaUrl = ''">移除</el-button></div></el-form-item></div>
            </section>
          </div>
        </template>
        <el-form-item v-if="dialog === 'user'" label="账号"><el-input v-model="form.account" :disabled="Boolean(editingId)" /></el-form-item>
        <el-form-item v-if="dialog !== 'recipe'" label="名称"><el-input v-model="form.name" /></el-form-item>
        <el-form-item v-if="dialog === 'user' && !editingId" label="初始密码"><el-input v-model="form.password" type="password" show-password /></el-form-item>
        <el-form-item v-if="dialog === 'store'" label="营业状态"><el-radio-group v-model="form.status"><el-radio-button value="OPEN">营业中</el-radio-button><el-radio-button value="CLOSED">已停业</el-radio-button></el-radio-group></el-form-item>
        <el-form-item v-if="dialog === 'store'" label="营业时间"><div class="time-fields"><el-time-select v-model="form.start" start="00:00" step="00:30" end="23:30" /><span>至</span><el-time-select v-model="form.end" start="00:00" step="00:30" end="23:30" /></div></el-form-item>
        <el-form-item v-if="dialog === 'store'" label="联系方式"><el-input v-model="form.contact" /></el-form-item>
        <el-form-item v-if="dialog === 'store'" label="取餐说明"><el-input v-model="form.pickupNote" /></el-form-item>
        <el-form-item v-if="dialog === 'group' || dialog === 'workflow'" label="门店"><el-select v-model="form.storeId" :disabled="Boolean(editingId)" @change="dialog === 'workflow' ? workflowStoreChanged(form.storeId) : groupStoreChanged()"><el-option v-for="item in stores" :key="item.id" :label="item.name" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'group'" label="组内成员"><el-select v-model="form.memberIds" multiple placeholder="选择该处理组成员"><el-option v-for="item in tertiary.filter(user => user.user_type === 'MERCHANT' && user.status === 'ACTIVE' && user.store_ids?.includes(form.storeId))" :key="item.id" :label="`${item.name}（${item.account}）`" :value="item.id" /></el-select><div class="form-help">成员必须先在“组织权限”中获得该门店授权。修改成员后，已有路由的候选接单人需要重新发布。</div></el-form-item>
        <el-form-item v-if="dialog === 'category'" label="排序"><el-input-number v-model="form.sortNo" :min="0" /></el-form-item>
        <el-form-item v-if="dialog === 'category'" label="状态"><el-switch v-model="form.status" active-value="ACTIVE" inactive-value="DISABLED" active-text="启用" inactive-text="停用" /></el-form-item>
        <el-form-item v-if="dialog === 'dish'" label="分类"><el-select v-model="form.categoryId"><el-option v-for="item in secondary" :key="item.id" :label="item.name" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'dish'" label="规格"><el-input v-model="form.skuName" /></el-form-item>
        <el-form-item v-if="dialog === 'dish'" label="价格（分）"><el-input-number v-model="form.price" :min="0" /></el-form-item>
        <el-form-item v-if="dialog === 'dish'" label="描述"><el-input v-model="form.description" type="textarea" /></el-form-item>
        <el-form-item v-if="dialog === 'dish'" label="菜品图片"><div class="asset-field"><img v-if="form.imageUrl" :src="form.imageUrl" class="asset-preview" alt="菜品图片" /><div v-else class="asset-placeholder"><el-icon><UploadFilled /></el-icon><span>尚未上传</span></div><el-upload :show-file-list="false" accept="image/jpeg,image/png,image/webp" :http-request="uploadDishImage" :disabled="Boolean(uploading)"><el-button :icon="UploadFilled" :loading="uploading === 'dish'">{{ form.imageUrl ? '替换图片' : '上传图片' }}</el-button></el-upload><el-button v-if="form.imageUrl" type="danger" plain @click="form.imageUrl = ''">移除</el-button><div class="form-help">支持 JPG、PNG、WebP，文件不超过 10MB，上传后存储到 MinIO。</div></div></el-form-item>
        <el-form-item v-if="dialog === 'workflow'" label="适用分类"><el-select v-model="form.categoryId" clearable placeholder="不限制分类（用于默认兜底规则）"><el-option v-for="item in workflowCategories.filter(category => category.status === 'ACTIVE')" :key="item.id" :label="item.name" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'workflow'" label="处理组"><el-select v-model="form.groupId" @change="workflowGroupChanged"><el-option v-for="item in secondary.filter(group => group.store_id === form.storeId)" :key="item.id" :label="item.name" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'workflow'" label="候选接单人"><el-select v-model="form.candidateUserIds" multiple placeholder="选择可抢单人员"><el-option v-for="item in tertiary.filter(user => user.user_type === 'MERCHANT' && user.status === 'ACTIVE' && user.group_ids?.includes(form.groupId))" :key="item.id" :label="`${item.name}（${item.account}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'workflow'" label="优先级"><el-input-number v-model="form.priority" /></el-form-item>
        <el-form-item v-if="dialog === 'workflow'" label="默认兜底规则"><el-switch v-model="form.isDefault" :disabled="Boolean(form.categoryId)" /><span class="field-tip">{{ form.categoryId ? '选择分类后自动作为专用规则' : '未选择分类时必须开启，用于接收未命中专用规则的菜品' }}</span></el-form-item>
        <el-form-item v-if="dialog === 'user'" label="角色"><el-select v-model="form.roleId"><el-option v-for="item in secondary" :key="item.id" :label="item.name" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'user'" label="所属门店"><el-select v-model="form.storeIds" multiple><el-option v-for="item in stores" :key="item.id" :label="item.name" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'user'" label="处理组"><el-select v-model="form.groupIds" multiple><el-option v-for="item in tertiary" :key="item.id" :label="item.name" :value="item.id" /></el-select></el-form-item>
        <el-form-item v-if="dialog === 'user'" label="状态"><el-switch v-model="form.status" active-value="ACTIVE" inactive-value="DISABLED" active-text="启用" inactive-text="停用" /></el-form-item>
      </el-form>
      <template #footer><el-button :disabled="saving" @click="dialog = ''">取消</el-button><el-button v-if="dialog === 'recipe'" type="primary" :loading="saving" @click="publishRecipe">保存并发布新版本</el-button><el-button v-else type="primary" :loading="saving" @click="saveEntity">保存</el-button></template>
    </el-dialog>
  </el-container>
</template>
