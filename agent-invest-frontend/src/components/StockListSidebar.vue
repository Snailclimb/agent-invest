<template>
  <div class="left-panel" :class="{ 'drawer-variant': variant === 'drawer' }">
    <div class="panel-header">
      <h3>自选股</h3>
      <div class="search-wrapper">
        <el-input
          v-model="searchKeyword"
          placeholder="搜索股票..."
          :prefix-icon="makePrefixIcon('mdi:magnify')"
          size="small"
          clearable
          @focus="searchFocused = true"
          @blur="onSearchBlur"
        />
        <!-- 搜索下拉框 -->
        <div v-if="searchFocused && searchKeyword.trim()" class="search-dropdown">
          <div v-if="searchLoading" class="search-dropdown-status">
            <el-icon class="is-loading"><Loading /></el-icon> 搜索中...
          </div>
          <template v-else-if="searchResults.length">
            <div
              v-for="stock in searchResults"
              :key="stock.stockCode"
              class="search-result-item"
              @mousedown.prevent="onSearchItemClick(stock)"
            >
              <div class="search-result-info">
                <span class="search-result-name">{{ stock.stockName }}</span>
                <span class="search-result-code">{{ stock.stockCode }}</span>
                <el-tag v-if="stock.fromWatchlist" size="small" type="info">自选</el-tag>
              </div>
              <div class="search-result-action">
                <template v-if="!stock.fromWatchlist">
                  <el-button text size="small" type="primary" @mousedown.prevent.stop="addStockToDefaultGroup(stock)">
                    <el-icon><Icon icon="mdi:plus" /></el-icon> 添加
                  </el-button>
                </template>
                <el-tag v-else size="small" type="success">点击选中</el-tag>
              </div>
            </div>
          </template>
          <div v-else-if="searchError" class="search-dropdown-status">{{ searchError }}</div>
          <div v-else class="search-dropdown-status">无匹配股票</div>
        </div>
      </div>
    </div>

    <div class="stock-list">
      <!-- 按分组展示 -->
      <div v-for="group in groupsWithStocks" :key="group.id" class="group-section">
          <div class="group-header" @click="toggleGroup(group.id)">
            <div class="group-left">
              <el-icon class="collapse-icon" :class="{ collapsed: collapsedGroups.has(group.id) }">
                <Icon icon="mdi:chevron-down" />
              </el-icon>
              <span class="group-name">{{ group.groupName }}</span>
            </div>
            <el-tag size="small" type="info" round>{{ group.stocks.length }}</el-tag>
          </div>
          <Transition name="slide">
            <div v-show="!collapsedGroups.has(group.id)" class="group-stocks">
              <div
                v-for="stock in group.stocks"
                :key="stock.stockCode"
                class="stock-item"
                :class="{
                  active: selectedStock?.stockCode === stock.stockCode,
                  up: getPriceClass(stock) === 'up',
                  down: getPriceClass(stock) === 'down'
                }"
              >
                <div class="stock-main" @click="$emit('select-stock', stock)">
                  <div class="stock-info">
                    <span class="stock-name">{{ stock.stockName }}</span>
                    <span class="stock-code">{{ stock.stockCode }}</span>
                  </div>
                  <div class="stock-price" :class="getPriceClass(stock)">
                    <span class="price-line">{{ formatPrice(stock.price) }}</span>
                    <span class="change-percent">{{ formatChange(stock.changePercent) }}</span>
                    <span class="market-cap">{{ formatMarketCap(stock.marketCap) }}</span>
                  </div>
                </div>
                <el-dropdown trigger="click" @command="(cmd) => handleStockCommand(cmd, stock)" class="stock-dropdown">
                  <span class="dropdown-trigger" @click.stop>
                    <el-icon :size="16"><Icon icon="mdi:dots-horizontal" /></el-icon>
                  </span>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="position">编辑持仓</el-dropdown-item>
                      <el-dropdown-item command="alert">创建预警</el-dropdown-item>
                      <el-dropdown-item command="remove">移除</el-dropdown-item>
                      <el-dropdown-item command="move" divided>移至分组</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </div>
              <div v-if="!group.stocks.length" class="group-empty">暂无股票</div>
            </div>
          </Transition>
        </div>
        <div v-if="!groupsWithStocks.length" class="empty-hint">
          <el-icon><Icon icon="mdi:star-outline" /></el-icon>
          <span>暂无自选股</span>
        </div>
    </div>

    <!-- Move to group dialog -->
    <el-dialog v-model="moveDialogVisible" title="移至分组" width="340px" :append-to-body="true">
      <div class="move-group-list">
        <div
          v-for="group in moveTargetGroups"
          :key="group.id"
          class="move-group-item"
          :class="{ active: moveTargetGroupId === group.id }"
          @click="moveTargetGroupId = group.id"
        >
          <span>{{ group.groupName }}</span>
          <el-tag size="small" type="info">{{ group.stockCount || 0 }}</el-tag>
        </div>
      </div>
      <div class="move-new-group">
        <el-input
          v-if="showNewGroupInput"
          v-model="newGroupName"
          placeholder="输入分组名称"
          size="small"
          @keyup.enter="createAndMoveToGroup"
          @keyup.escape="showNewGroupInput = false"
        >
          <template #append>
            <el-button @click="createAndMoveToGroup" :loading="creatingGroup">确定</el-button>
          </template>
        </el-input>
        <el-button v-else text size="small" @click="showNewGroupInput = true" class="new-group-btn">
          <el-icon><Icon icon="mdi:plus" /></el-icon> 新建分组
        </el-button>
      </div>
      <template #footer>
        <el-button @click="moveDialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="!moveTargetGroupId" @click="confirmMoveGroup">确定</el-button>
      </template>
    </el-dialog>

    <!-- Edit position dialog -->
    <el-dialog v-model="positionDialogVisible" :title="`编辑持仓 — ${positionStock?.stockName || ''}`" width="360px" :append-to-body="true">
      <el-form label-width="80px">
        <el-form-item label="成本价">
          <el-input-number v-model="positionForm.costPrice" :min="0.01" :precision="2" :step="0.1" style="width: 100%" placeholder="买入成本价" />
        </el-form-item>
        <el-form-item label="持仓数量">
          <el-input-number v-model="positionForm.volume" :min="0" :step="100" style="width: 100%" placeholder="可选" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="positionDialogVisible = false">取消</el-button>
        <el-button type="danger" text @click="clearPosition" :disabled="!positionStock?.costPrice">清除持仓</el-button>
        <el-button type="primary" @click="savePosition" :loading="positionSaving">保存</el-button>
      </template>
    </el-dialog>

    <!-- Bottom add button -->
    <div class="add-stock-bar">
      <template v-if="!showAddSearch">
        <el-button text size="small" @click="showAddSearch = true" class="add-trigger">
          <el-icon><Icon icon="mdi:plus" /></el-icon>
          <span>添加股票</span>
        </el-button>
      </template>
      <template v-else>
        <div class="add-search-area">
          <el-input
            v-model="addSearchKeyword"
            placeholder="搜索全市场股票..."
            size="small"
            clearable
          >
            <template #prefix>
              <el-icon><Icon icon="mdi:magnify" /></el-icon>
            </template>
          </el-input>
          <el-button text size="small" @click="closeAddSearch" class="close-add-btn">
            <el-icon><Icon icon="mdi:close" /></el-icon>
          </el-button>
        </div>
        <div v-if="addSearchLoading" class="add-search-status">搜索中...</div>
        <div v-else-if="addSearchError" class="add-search-status">{{ addSearchError }}</div>
        <div v-else-if="addSearchResults.length" class="add-search-results">
          <div
            v-for="item in addSearchResults"
            :key="item.stockCode"
            class="add-search-item"
            @click="addStockToDefaultGroup(item)"
          >
            <span class="add-code">{{ item.stockCode }}</span>
            <span class="add-name">{{ item.stockName }}</span>
            <el-tag v-if="isStockInAnyGroup(item.stockCode)" size="small" type="info">已添加</el-tag>
            <el-tag v-else size="small" type="primary">添加</el-tag>
          </div>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { Loading } from '@element-plus/icons-vue'
import { Icon } from '@iconify/vue'
import { makePrefixIcon } from '@/utils/iconHelpers'
import { watchlistApi } from '@/api/watchlist'
import { marketApi } from '@/api/market'
import { formatPrice, formatChange, formatMarketCap } from '@/utils/format'
import { isDuringTradingHours } from '@/utils/market'
import { buildAlertQuery } from '@/utils/alertNavigation'
import { useStockSearch } from '@/composables/useStockSearch'
import { buildQuoteSWRKey, revalidateSWR } from '@/utils/passiveSWR'
import { groupWatchlistStocks } from '@/utils/marketOverview'

const props = defineProps({
  selectedStock: { type: Object, default: null },
  variant: { type: String, default: 'sidebar' }
})

const emit = defineEmits(['select-stock'])
const router = useRouter()

// State
const searchKeyword = ref('')
const searchFocused = ref(false)
const groups = ref([])
const groupStocksMap = ref({})  // { groupId: [stocks] }
const watchlistQuotes = ref({})
const collapsedGroups = ref(new Set())
let quoteRefreshTimer = null
let isMounted = true

// Move-to-group state
const moveDialogVisible = ref(false)
const moveStock = ref(null)
const moveTargetGroups = ref([])
const moveTargetGroupId = ref(null)
const showNewGroupInput = ref(false)
const newGroupName = ref('')
const creatingGroup = ref(false)

// Position edit state
const positionDialogVisible = ref(false)
const positionStock = ref(null)
const positionSaving = ref(false)
const positionForm = reactive({ costPrice: null, volume: null })

// Add stock state
const showAddSearch = ref(false)
const addSearchKeyword = ref('')

// ==================== Helpers ====================

const getPriceClass = (stock) => {
  const change = Number(stock?.changePercent)
  if (!Number.isFinite(change)) return ''
  if (change > 0) return 'up'
  if (change < 0) return 'down'
  return ''
}

// ==================== Computed ====================

const groupsWithStocks = computed(() => {
  return groups.value.map(group => {
    const rawStocks = groupStocksMap.value[group.id] || []
    const stocks = rawStocks.map(s => {
      const quoteKey = (s.stockCode || s.code || '').toLowerCase()
      const quote = watchlistQuotes.value[quoteKey]
      return {
        ...s,
        stockCode: s.stockCode || s.code || '',
        stockName: s.stockName || s.name || '',
        fromWatchlist: true,
        price: quote?.price ?? s.price,
        changePercent: quote?.changePercent ?? s.changePercent,
        marketCap: quote?.marketCap ?? s.marketCap,
        preClose: quote?.preClose ?? s.preClose
      }
    })
    return { ...group, stocks }
  })
})

const searchableWatchlistStocks = computed(() => groupsWithStocks.value.flatMap(group => group.stocks))
const {
  results: searchResults,
  loading: searchLoading,
  error: searchError
} = useStockSearch({
  keyword: searchKeyword,
  localStocks: searchableWatchlistStocks
})
const {
  results: addSearchResults,
  loading: addSearchLoading,
  error: addSearchError
} = useStockSearch({ keyword: addSearchKeyword })

// ==================== Data loading ====================

const loadAllData = async () => {
  try {
    const [groupsRes, stocksRes] = await Promise.all([
      watchlistApi.getGroups(),
      watchlistApi.getAllStocks()
    ])
    const groupList = groupsRes.data || []
    groups.value = groupList
    groupStocksMap.value = groupWatchlistStocks(groupList, stocksRes.data || [])
  } catch (e) {
    console.error('加载自选股数据失败', e)
  }
}

const fetchWatchlistQuotes = async (force = false) => {
  if (document.hidden) return
  const allStocks = Object.values(groupStocksMap.value).flat()
  if (!allStocks.length) return
  const codes = allStocks.map(s => s.stockCode || s.code).filter(Boolean)
  if (!codes.length) return
  try {
    const data = await revalidateSWR({
      key: buildQuoteSWRKey(codes),
      ttl: 10_000,
      force,
      loader: async () => (await marketApi.getQuotes(codes)).data || []
    })
    if (!isMounted) return
    if (Array.isArray(data)) {
      const map = {}
      for (const q of data) {
        const code = (q.code || q.stockCode || '').toLowerCase()
        if (code) map[code] = q
      }
      watchlistQuotes.value = map
    }
  } catch (e) {
    console.error('自选股行情批量获取失败', e)
  }
}

const startQuoteRefresh = () => {
  stopQuoteRefresh()
  if (document.hidden) return
  fetchWatchlistQuotes()
  if (isDuringTradingHours()) {
    quoteRefreshTimer = setInterval(() => {
      fetchWatchlistQuotes()
      if (!isDuringTradingHours()) stopQuoteRefresh()
    }, 30000)
  }
}

const handleVisibilityChange = () => {
  if (document.hidden) {
    stopQuoteRefresh()
    return
  }
  startQuoteRefresh()
}

const stopQuoteRefresh = () => {
  if (quoteRefreshTimer) {
    clearInterval(quoteRefreshTimer)
    quoteRefreshTimer = null
  }
}

// ==================== Group collapse ====================

const toggleGroup = (groupId) => {
  const next = new Set(collapsedGroups.value)
  if (next.has(groupId)) {
    next.delete(groupId)
  } else {
    next.add(groupId)
  }
  collapsedGroups.value = next
}

// ==================== Stock commands ====================

const findOriginalStock = (stockCode) => {
  for (const stocks of Object.values(groupStocksMap.value)) {
    const found = stocks.find(
      s => (s.stockCode || s.code || '').toLowerCase() === stockCode.toLowerCase()
    )
    if (found) return found
  }
  return null
}

const handleStockCommand = async (command, stock) => {
  if (command === 'position') {
    const original = findOriginalStock(stock.stockCode)
    positionStock.value = original || stock
    positionForm.costPrice = original?.costPrice ? Number(original.costPrice) : null
    positionForm.volume = original?.volume || null
    positionDialogVisible.value = true
  } else if (command === 'alert') {
    openAlertCenter(stock)
  } else if (command === 'remove') {
    try {
      const original = findOriginalStock(stock.stockCode)
      if (original?.id) {
        await watchlistApi.removeStock(original.id)
        ElMessage.success('已移除')
        await loadAllData()
        await fetchWatchlistQuotes()
      }
    } catch (e) {
      ElMessage.error('移除失败')
    }
  } else if (command === 'move') {
    moveStock.value = stock
    moveTargetGroupId.value = null
    showNewGroupInput.value = false
    newGroupName.value = ''
    moveTargetGroups.value = groups.value
    moveDialogVisible.value = true
  }
}

const savePosition = async () => {
  if (!positionForm.costPrice || positionForm.costPrice <= 0) {
    ElMessage.warning('请输入有效的成本价')
    return
  }
  try {
    positionSaving.value = true
    await watchlistApi.updatePosition(positionStock.value.id, positionForm.costPrice, positionForm.volume)
    ElMessage.success('持仓信息已保存')
    positionDialogVisible.value = false
    await loadAllData()
    await fetchWatchlistQuotes()
  } catch (e) {
    ElMessage.error(e.message || '保存失败')
  } finally {
    positionSaving.value = false
  }
}

const clearPosition = async () => {
  try {
    await watchlistApi.updatePosition(positionStock.value.id, null, null)
    ElMessage.success('持仓信息已清除')
    positionDialogVisible.value = false
    await loadAllData()
    await fetchWatchlistQuotes()
  } catch (e) {
    ElMessage.error('清除失败')
  }
}

const openAlertCenter = (stock) => {
  router.push({ name: 'Alerts', query: buildAlertQuery(stock) })
}

const createAndMoveToGroup = async () => {
  const name = newGroupName.value.trim()
  if (!name) return
  creatingGroup.value = true
  try {
    const res = await watchlistApi.createGroup(name)
    const newGroup = res.data
    if (newGroup) {
      groups.value = [...groups.value, newGroup]
      moveTargetGroups.value = groups.value
      moveTargetGroupId.value = newGroup.id
      showNewGroupInput.value = false
      ElMessage.success(`分组「${name}」已创建`)
    }
  } catch (e) {
    ElMessage.error('创建分组失败')
  } finally {
    creatingGroup.value = false
  }
}

const confirmMoveGroup = async () => {
  if (!moveTargetGroupId.value || !moveStock.value) return
  const stock = moveStock.value
  try {
    await watchlistApi.addStock(moveTargetGroupId.value, stock.stockCode, stock.stockName)
    const original = findOriginalStock(stock.stockCode)
    if (original?.id) {
      await watchlistApi.removeStock(original.id)
    }
    ElMessage.success('已移动至分组')
    moveDialogVisible.value = false
    await loadAllData()
    await fetchWatchlistQuotes()
  } catch (e) {
    ElMessage.error(e.message || '移动失败')
  }
}

// ==================== Search add ====================

const handleAddCommand = async (command, stock) => {
  if (!command.startsWith('add:')) return
  const groupId = Number(command.split(':')[1])
  if (isStockInAnyGroup(stock.stockCode)) {
    ElMessage.info('该股票已在自选股中')
    return
  }
  try {
    await watchlistApi.addStock(groupId, stock.stockCode, stock.stockName)
    ElMessage.success(`已添加 ${stock.stockName}`)
    await loadAllData()
    await fetchWatchlistQuotes()
  } catch (e) {
    ElMessage.error(e.message || '添加失败')
  }
}

const isStockInAnyGroup = (stockCode) => {
  if (!stockCode) return false
  return Object.values(groupStocksMap.value)
    .flat()
    .some(s => (s.stockCode || s.code || '').toLowerCase() === stockCode.toLowerCase())
}

const closeAddSearch = () => {
  showAddSearch.value = false
  addSearchKeyword.value = ''
}

const addStockToDefaultGroup = async (stock) => {
  if (isStockInAnyGroup(stock.stockCode)) {
    ElMessage.info('该股票已在自选股中')
    return
  }
  const defaultGroup = groups.value.find(g => g.groupName === '默认关注') || groups.value[0]
  if (!defaultGroup) {
    ElMessage.warning('请先创建分组')
    return
  }
  try {
    await watchlistApi.addStock(defaultGroup.id, stock.stockCode, stock.stockName)
    ElMessage.success(`已添加 ${stock.stockName}`)
    await loadAllData()
    await fetchWatchlistQuotes()
  } catch (e) {
    ElMessage.error(e.message || '添加失败')
  }
}

const onSearchBlur = () => {
  setTimeout(() => { searchFocused.value = false }, 200)
}

const onSearchItemClick = (stock) => {
  if (stock.fromWatchlist) {
    emit('select-stock', stock)
  }
  searchKeyword.value = ''
  searchFocused.value = false
}

// ==================== Expose & Lifecycle ====================

defineExpose({ loadAllData, fetchWatchlistQuotes })

onMounted(async () => {
  await loadAllData()
  document.addEventListener('visibilitychange', handleVisibilityChange)
  startQuoteRefresh()
})

onBeforeUnmount(() => {
  isMounted = false
  document.removeEventListener('visibilitychange', handleVisibilityChange)
  stopQuoteRefresh()
})
</script>

<style scoped>
.left-panel {
  flex: 0 0 280px;
  background: var(--glass-bg);
  border: 1px solid var(--glass-border);
  border-radius: 12px;
  box-shadow: var(--glass-shadow);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transition: var(--transition-theme);
  width: 280px;
  min-width: 260px;
}

.panel-header {
  padding: 12px 14px 10px;
  border-bottom: 1px solid var(--border-secondary);
  display: flex;
  flex-direction: column;
  gap: 8px;
  background: var(--bg-tertiary);
  transition: var(--transition-theme);
}

.panel-header h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
}

/* ========== Search Dropdown ========== */
.search-wrapper {
  position: relative;
}

.search-dropdown {
  position: absolute;
  top: 100%;
  left: 0;
  right: 0;
  z-index: 100;
  background: var(--bg-secondary);
  border: 1px solid var(--border-primary);
  border-radius: 6px;
  box-shadow: var(--shadow-sm);
  max-height: 280px;
  overflow-y: auto;
  margin-top: 4px;
}

.search-dropdown-status {
  padding: 12px;
  text-align: center;
  font-size: 12px;
  color: var(--text-tertiary);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.search-result-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 12px;
  cursor: pointer;
  transition: background 0.15s ease;
}

.search-result-item:hover {
  background: var(--bg-hover);
}

.search-result-info {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.search-result-name {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.search-result-code {
  font-size: 11px;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.search-result-action {
  flex-shrink: 0;
}

.stock-list {
  flex: 1;
  overflow-y: auto;
  padding: 4px 6px;
}

/* ========== Group Section ========== */
.group-section {
  margin-bottom: 2px;
}

.group-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 10px;
  cursor: pointer;
  border-radius: 6px;
  transition: background 0.15s ease;
  user-select: none;
}

.group-header:hover {
  background: var(--bg-hover);
}

.group-left {
  display: flex;
  align-items: center;
  gap: 4px;
}

.collapse-icon {
  font-size: 12px;
  color: var(--text-tertiary);
  transition: transform 0.2s ease;
}

.collapse-icon.collapsed {
  transform: rotate(-90deg);
}

.group-name {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-secondary);
}

.group-stocks {
  overflow: hidden;
}

.group-empty {
  padding: 8px 14px 8px 30px;
  font-size: 12px;
  color: var(--text-tertiary);
}

/* Slide transition */
.slide-enter-active,
.slide-leave-active {
  transition: max-height 0.25s ease, opacity 0.2s ease;
  max-height: 2000px;
}

.slide-enter-from,
.slide-leave-to {
  max-height: 0;
  opacity: 0;
}

/* ========== Stock Item ========== */
.stock-item {
  padding: 10px 12px;
  cursor: default;
  display: flex;
  justify-content: space-between;
  align-items: center;
  transition: all 0.15s ease;
  margin: 2px 0;
  border-radius: 8px;
  border-left: 3px solid transparent;
  gap: 4px;
}

.stock-item:hover {
  background: var(--bg-hover);
}

.stock-item.active {
  background: var(--bg-active);
  border-left-color: var(--primary);
}

.stock-item.up {
  border-left-color: var(--stock-up);
}

.stock-item.down {
  border-left-color: var(--stock-down);
}

.stock-main {
  flex: 1;
  display: flex;
  justify-content: space-between;
  align-items: center;
  cursor: pointer;
  min-width: 0;
}

.stock-info {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  min-width: 0;
}

.stock-name {
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 110px;
}

.stock-code {
  font-weight: 400;
  font-size: 11px;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.market-tag {
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--bg-tertiary);
  color: var(--text-tertiary);
  flex-shrink: 0;
}

.stock-price {
  text-align: right;
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 1px;
}

.stock-price.up {
  color: var(--stock-up);
}

.stock-price.down {
  color: var(--stock-down);
}

.price-line {
  font-size: 13px;
  font-weight: 500;
}

.change-percent {
  font-size: 11px;
  font-weight: 400;
}

.market-cap {
  font-size: 10px;
  font-weight: 400;
  color: var(--text-tertiary);
}

/* ========== Dropdown ========== */
.stock-dropdown {
  flex-shrink: 0;
  opacity: 0;
  transition: opacity 0.15s ease;
}

.stock-item:hover .stock-dropdown {
  opacity: 1;
}

.dropdown-trigger {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 4px;
  cursor: pointer;
  color: var(--text-tertiary);
  transition: all 0.15s ease;
}

.dropdown-trigger:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

/* ========== Empty / Loading ========== */
.empty-hint {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 32px 16px;
  color: var(--text-tertiary);
  font-size: 13px;
}

.search-loading {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 16px;
  color: var(--text-tertiary);
  font-size: 12px;
  justify-content: center;
}

/* ========== Move Group Dialog ========== */
.move-group-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 200px;
  overflow-y: auto;
  margin-bottom: 12px;
}

.move-group-item {
  padding: 10px 12px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-radius: 8px;
  cursor: pointer;
  border: 1px solid transparent;
  transition: all 0.15s ease;
}

.move-group-item:hover {
  background: var(--bg-hover);
}

.move-group-item.active {
  border-color: var(--primary);
  background: var(--bg-active);
}

.move-new-group {
  border-top: 1px solid var(--border-secondary);
  padding-top: 12px;
}

.new-group-btn {
  width: 100%;
  justify-content: center;
  color: var(--text-tertiary);
}

.new-group-btn:hover {
  color: var(--primary);
}

/* ========== Add Stock Bar ========== */
.add-stock-bar {
  padding: 8px 12px;
  border-top: 1px solid var(--border-secondary);
  background: var(--bg-tertiary);
}

.add-trigger {
  width: 100%;
  justify-content: center;
  color: var(--text-tertiary);
}

.add-trigger:hover {
  color: var(--primary);
}

.add-search-area {
  display: flex;
  align-items: center;
  gap: 4px;
}

.add-search-area .el-input {
  flex: 1;
}

.close-add-btn {
  flex-shrink: 0;
}

.add-search-status {
  padding: 8px;
  color: var(--text-tertiary);
  font-size: 12px;
  text-align: center;
}

.add-search-results {
  max-height: 180px;
  overflow-y: auto;
}

.add-search-item {
  padding: 8px 10px;
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  border-radius: 4px;
  transition: background 0.15s ease;
}

.add-search-item:hover {
  background: var(--bg-hover);
}

.add-code {
  font-weight: 600;
  font-size: 12px;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.add-name {
  flex: 1;
  font-size: 12px;
  color: var(--text-secondary);
}

@media (max-width: 1280px) {
  .left-panel {
    flex-basis: 260px;
    width: 260px;
  }
}

@media (max-width: 1024px) {
  .left-panel {
    flex-basis: 200px;
    width: 200px;
    min-width: 180px;
  }

  .stock-name {
    max-width: 80px;
  }
}

@media (max-width: 768px) {
  .left-panel {
    flex: 0 0 auto;
    width: 100%;
    min-width: 0;
    max-height: 260px;
    border-radius: var(--radius-lg);
  }

  .stock-name {
    max-width: 120px;
  }
}
.left-panel.drawer-variant { width:100%; min-width:0; max-height:none; height:100%; border:0; box-shadow:none; }
</style>
