<template>
  <div class="page-container">
    <PageHeader title="Agent 能力" subtitle="管理自有技能，并浏览技能市场安装到技能库。" />
    <el-tabs v-model="activeTab">
      <el-tab-pane label="我的技能" name="user">
        <el-card :body-style="{ padding: '16px' }">
          <template #header>
            <div class="card-header">
              <span>我的技能</span>
              <div class="card-header-actions">
                <el-button @click="showCreateDialog">新建技能</el-button>
                <el-button type="primary" @click="activeTab = 'market'">
                  <el-icon><Shop /></el-icon> 浏览技能市场
                </el-button>
              </div>
            </div>
          </template>

          <el-table :data="userSkills" class="skill-table" style="width: 100%" v-loading="loading">
            <el-table-column prop="name" label="名称" min-width="140" />
            <el-table-column prop="description" label="描述" min-width="160" show-overflow-tooltip />
            <el-table-column label="标签" min-width="110">
              <template #default="{ row }">
                <el-tag v-for="tag in (row.tags || [])" :key="tag" size="small" style="margin-right: 4px">
                  {{ tag }}
                </el-tag>
                <span v-if="!row.tags?.length" class="dash-text">-</span>
              </template>
            </el-table-column>
            <el-table-column label="适用角色" min-width="130">
              <template #default="{ row }">
                <template v-if="row.applicableRoles?.length">
                  <el-tag
                    v-for="r in row.applicableRoles"
                    :key="r"
                    size="small"
                    type="warning"
                    style="margin-right: 4px"
                  >{{ roleLabelMap[r] || r }}</el-tag>
                </template>
                <el-tag v-else size="small" type="info">全部角色</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="version" label="版本" width="60" align="center" header-align="center" />
            <el-table-column prop="updatedAt" label="更新时间" width="140" align="right" header-align="right">
              <template #default="{ row }">{{ formatQuoteUpdateTime(row.updatedAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="128" fixed="right" align="center" header-align="center">
              <template #default="{ row }">
                <CompactRowActions
                  :primary-action="editRowAction"
                  :menu-actions="skillMenuActions"
                  @select="(command) => handleSkillAction(command, row)"
                />
              </template>
            </el-table-column>
          </el-table>

          <div v-loading="loading" class="user-skill-list">
            <article v-for="row in userSkills" :key="row.id" class="user-skill-list-item">
              <div class="user-skill-list-main">
                <span class="user-skill-name">{{ row.name }}</span>
                <el-tag size="small" type="info">v{{ row.version }}</el-tag>
              </div>

              <p class="user-skill-description">{{ row.description || '-' }}</p>

              <div class="user-skill-section">
                <span class="user-skill-section-label">标签</span>
                <div class="user-skill-tags">
                  <el-tag v-for="tag in (row.tags || [])" :key="tag" size="small">{{ tag }}</el-tag>
                  <span v-if="!row.tags?.length" class="dash-text">-</span>
                </div>
              </div>

              <div class="user-skill-section">
                <span class="user-skill-section-label">适用角色</span>
                <div class="user-skill-tags">
                  <template v-if="row.applicableRoles?.length">
                    <el-tag
                      v-for="role in row.applicableRoles"
                      :key="role"
                      size="small"
                      type="warning"
                    >{{ roleLabelMap[role] || role }}</el-tag>
                  </template>
                  <el-tag v-else size="small" type="info">全部角色</el-tag>
                </div>
              </div>

              <div class="user-skill-list-sub">
                <span>更新时间</span>
                <span>{{ formatQuoteUpdateTime(row.updatedAt) }}</span>
              </div>

              <div class="user-skill-actions">
                <CompactRowActions
                  :primary-action="editRowAction"
                  :menu-actions="skillMenuActions"
                  @select="(command) => handleSkillAction(command, row)"
                />
              </div>
            </article>
          </div>
          <el-empty v-if="!loading && userSkills.length === 0" description="您还没有安装任何技能，去技能市场看看吧">
            <el-button type="primary" @click="activeTab = 'market'">浏览技能市场</el-button>
          </el-empty>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="技能市场" name="market">
        <el-card :body-style="{ padding: '16px' }">
          <template #header>
            <div class="card-header">
              <span>技能市场</span>
              <span class="header-tip">选择您需要的技能安装到您的技能库</span>
            </div>
          </template>

          <div class="market-grid" v-loading="marketLoading">
            <div
              v-for="skill in marketSkills"
              :key="skill.id"
              class="market-card"
              :class="{ 'is-installed': skill.installed }"
            >
              <div class="market-card-header">
                <el-tag size="small" type="info">系统预置</el-tag>
                <el-tag v-if="skill.installed" type="success" size="small">已安装</el-tag>
              </div>
              <h3 class="market-card-title">{{ skill.name }}</h3>
              <p class="market-card-desc">{{ skill.description }}</p>
              <div class="market-card-tags">
                <el-tag
                  v-for="tag in (skill.tags || [])"
                  :key="tag"
                  size="small"
                  style="margin-right: 4px"
                >{{ tag }}</el-tag>
              </div>
              <div class="market-card-roles" v-if="skill.applicableRoles?.length">
                <el-tag
                  v-for="r in skill.applicableRoles"
                  :key="r"
                  size="small"
                  type="warning"
                  style="margin-right: 4px"
                >{{ roleLabelMap[r] || r }}</el-tag>
              </div>
              <div class="market-card-roles" v-else>
                <el-tag size="small" type="info">全部角色</el-tag>
              </div>
              <div class="market-card-footer">
                <span class="market-card-version">v{{ skill.version }}</span>
                <el-button
                  v-if="!skill.installed"
                  type="primary"
                  size="small"
                  @click="installSkill(skill)"
                  :loading="installingId === skill.id"
                >安装</el-button>

              </div>
            </div>
          </div>
          <el-empty v-if="!marketLoading && marketSkills.length === 0" description="暂无可用技能" />
        </el-card>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="dialogVisible" :title="isEdit ? '编辑技能' : '新建技能'" width="min(640px, calc(100vw - 24px))" @close="resetForm">
      <el-form ref="formRef" :model="form" :rules="formRules" label-width="100px">
        <el-form-item label="技能名称" prop="name">
          <el-input v-model="form.name" placeholder="如 graham_value_investing" />
        </el-form-item>
        <el-form-item label="描述" prop="description">
          <el-input v-model="form.description" placeholder="简要描述该技能的用途" />
        </el-form-item>
        <el-form-item label="标签">
          <el-select v-model="form.tags" multiple filterable allow-create default-first-option placeholder="输入后回车添加">
            <el-option v-for="tag in commonTags" :key="tag" :label="tag" :value="tag" />
          </el-select>
        </el-form-item>
        <el-form-item label="适用角色">
          <el-select v-model="form.applicableRoles" multiple placeholder="留空表示所有角色可用">
            <el-option v-for="r in roleOptions" :key="r.value" :label="r.label" :value="r.value" />
          </el-select>
          <div class="form-item-tip">选择哪些 Agent 角色可使用此技能，留空则所有角色均可使用。</div>
        </el-form-item>
        <el-form-item label="技能内容" prop="skillContent">
          <div class="skill-editor-wrap">
            <div class="skill-editor-toolbar">
              <el-button size="small" @click="insertTemplate">插入模板</el-button>
              <el-button size="small" @click="checkFormat">检查格式</el-button>
            </div>
            <code-mirror
              v-model="form.skillContent"
              class="skill-editor"
              :basic="true"
              :lang="markdownLang"
              :wrap="true"
              placeholder="# 分析框架名称

## 核心原则
...

## 分析步骤
..."
            />
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="saveSkill" :loading="saving">保存</el-button>
      </template>
    </el-dialog>

    <!-- 版本历史抽屉 -->
    <el-drawer
      v-model="historyDrawerVisible"
      :title="`版本历史 — ${historySkillName}`"
      size="520px"
      destroy-on-close
    >
      <div v-loading="historyLoading" class="history-drawer">
        <el-timeline>
          <el-timeline-item
            v-for="item in historyList"
            :key="item.version"
            :timestamp="formatQuoteUpdateTime(item.createdAt)"
            placement="top"
            :type="item.isCurrent ? 'primary' : ''"
            :hollow="!item.isCurrent"
          >
            <div class="history-item">
              <div class="history-item-header">
                <span class="history-version-tag">v{{ item.version }}</span>
                <el-tag v-if="item.isCurrent" type="success" size="small">当前版本</el-tag>
              </div>
              <p class="history-item-desc">{{ item.description || '-' }}</p>
              <div class="history-item-actions">
                <el-button link size="small" @click="viewVersion(item)">查看内容</el-button>
                <el-button
                  v-if="!item.isCurrent"
                  link
                  size="small"
                  type="warning"
                  @click="rollbackVersion(item)"
                >回滚到此版本</el-button>
              </div>
            </div>
          </el-timeline-item>
        </el-timeline>
        <el-empty v-if="!historyLoading && historyList.length <= 1" description="暂无历史版本" />
      </div>
    </el-drawer>

    <!-- 版本内容预览弹窗 -->
    <el-dialog
      v-model="versionPreviewVisible"
      :title="`版本内容 — v${previewVersion?.version}`"
      width="min(640px, calc(100vw - 24px))"
      destroy-on-close
    >
      <div v-loading="previewLoading" class="version-preview">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="描述">{{ previewVersion?.description || '-' }}</el-descriptions-item>
          <el-descriptions-item label="版本">
            v{{ previewVersion?.version }}
            <el-tag v-if="previewVersion?.isCurrent" type="success" size="small" style="margin-left: 8px">当前版本</el-tag>
          </el-descriptions-item>
        </el-descriptions>
        <div class="version-preview-content">
          <div class="version-preview-content-header">
            <span>技能内容</span>
            <el-button
              v-if="previewVersion && !previewVersion.isCurrent"
              size="small"
              type="warning"
              @click="rollbackFromPreview"
            >回滚到此版本</el-button>
          </div>
          <pre class="skill-content-pre">{{ previewVersion?.skillContent }}</pre>
        </div>
      </div>
    </el-dialog>

    <!-- 使用效果统计抽屉 -->
    <el-drawer
      v-model="statsDrawerVisible"
      :title="`使用效果统计 — ${statsSkillName}`"
      size="600px"
      destroy-on-close
    >
      <div v-loading="statsLoading" class="stats-drawer">
        <div class="stats-toolbar">
          <span class="stats-toolbar-label">时间范围</span>
          <el-radio-group v-model="statsDays" size="small" @change="loadStats">
            <el-radio-button :value="7">近 7 天</el-radio-button>
            <el-radio-button :value="30">近 30 天</el-radio-button>
            <el-radio-button :value="90">近 90 天</el-radio-button>
          </el-radio-group>
        </div>

        <template v-if="statsData">
          <!-- 顶部统计卡片 -->
          <div class="stats-cards">
            <div class="stats-card">
              <div class="stats-card-value">{{ statsData.assignedCount }}</div>
              <div class="stats-card-label">分配次数</div>
            </div>
            <div class="stats-card">
              <div class="stats-card-value">{{ formatPercent(statsData.loadRate) }}</div>
              <div class="stats-card-label">加载率</div>
              <div class="stats-card-hint">仅 SkillBox 模式</div>
            </div>
            <div class="stats-card">
              <div class="stats-card-value">{{ formatPercent(statsData.referenceRate) }}</div>
              <div class="stats-card-label">输出体现率</div>
            </div>
            <div class="stats-card">
              <div class="stats-card-value">{{ statsData.assignedCount > 0 ? '有' : '无' }}</div>
              <div class="stats-card-label">使用记录</div>
            </div>
          </div>

          <!-- 角色分布 -->
          <div class="stats-section" v-if="statsData.roleStats?.length">
            <h4 class="stats-section-title">角色分布</h4>
            <el-table :data="statsData.roleStats" border size="small">
              <el-table-column label="角色" min-width="100">
                <template #default="{ row }">{{ roleLabelMap[row.roleCode] || row.roleCode }}</template>
              </el-table-column>
              <el-table-column prop="assignedCount" label="分配次数" width="90" align="center" />
              <el-table-column prop="referencedCount" label="体现次数" width="90" align="center" />
              <el-table-column label="体现率" width="100" align="center">
                <template #default="{ row }">
                  <el-progress
                    :percentage="Math.round(row.referenceRate * 100)"
                    :stroke-width="6"
                  />
                </template>
              </el-table-column>
            </el-table>
          </div>

          <!-- 缺失原因 -->
          <div class="stats-section" v-if="statsData.missingReasonStats?.length">
            <h4 class="stats-section-title">缺失原因分布</h4>
            <div class="stats-reasons">
              <div v-for="item in statsData.missingReasonStats" :key="item.reason" class="stats-reason-item">
                <span class="stats-reason-label">{{ item.reasonLabel }}</span>
                <span class="stats-reason-count">{{ item.count }} 次</span>
              </div>
            </div>
          </div>

          <!-- 最近使用记录 -->
          <div class="stats-section" v-if="statsData.recentAudits?.length">
            <h4 class="stats-section-title">最近使用记录</h4>
            <el-table :data="statsData.recentAudits" border size="small">
              <el-table-column label="时间" width="140">
                <template #default="{ row }">{{ formatStatsTime(row.createdAt) }}</template>
              </el-table-column>
              <el-table-column label="角色" width="90">
                <template #default="{ row }">{{ roleLabelMap[row.roleCode] || row.roleCode }}</template>
              </el-table-column>
              <el-table-column label="方式" width="80">
                <template #default="{ row }">{{ row.injectionMode === 'DIRECT_PROMPT' ? '直注' : 'SkillBox' }}</template>
              </el-table-column>
              <el-table-column label="体现" width="60" align="center">
                <template #default="{ row }">
                  <el-tag v-if="row.referencedInOutput" type="success" size="small">是</el-tag>
                  <el-tag v-else type="warning" size="small">否</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="缺失原因" min-width="100">
                <template #default="{ row }">
                  <span v-if="row.missingReason" class="text-danger">{{ missingReasonLabel(row.missingReason) }}</span>
                  <span v-else class="text-muted">-</span>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <el-empty v-if="statsData.assignedCount === 0" description="该时间段内暂无使用记录" />
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, watch, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import { Shop } from '@element-plus/icons-vue'
import CodeMirror from 'vue-codemirror6'
import { markdown } from '@codemirror/lang-markdown'
import dayjs from 'dayjs'
import { skillApi } from '@/api/skill'
import CompactRowActions from '@/components/CompactRowActions.vue'
import { editRowAction, skillMenuActions } from '@/utils/rowActions'
import { formatQuoteUpdateTime } from '@/utils/format'
import { MISSING_REASON_MAP, missingReasonLabel, ROLE_NAME_MAP } from '@/constants/skill'

const activeTab = ref('user')
const allSkills = ref([])
const marketSkills = ref([])
const loading = ref(false)
const marketLoading = ref(false)
const dialogVisible = ref(false)
const isEdit = ref(false)
const saving = ref(false)
const installingId = ref(null)
const markdownLang = markdown()

const formRef = ref(null)
const commonTags = ['VALUE', 'GROWTH', 'TECHNICAL', 'FUNDAMENTAL', 'PRICE_ACTION', 'MOMENTUM', 'MACRO']

const roleOptions = [
  { label: '研究员', value: 'RESEARCHER' },
  { label: '技术分析师', value: 'TECHNICAL_ANALYST' },
  { label: '舆情分析师', value: 'SENTIMENT_ANALYST' },
  { label: '投资经理', value: 'PORTFOLIO_MANAGER' }
]
const roleLabelMap = ROLE_NAME_MAP

const formRules = {
  name: [{ required: true, message: '请输入技能名称', trigger: 'blur' }],
  description: [{ required: true, message: '请输入描述', trigger: 'blur' }],
  skillContent: [{ required: true, message: '请输入技能内容', trigger: 'change' }],
}

const createDefaultForm = () => ({
  id: null,
  name: '',
  description: '',
  skillContent: '',
  tags: [],
  applicableRoles: []
})
const form = reactive(createDefaultForm())

// 只显示用户的技能（system=false）
const userSkills = computed(() => allSkills.value.filter(s => !s.system))

const loadSkills = async () => {
  loading.value = true
  try {
    const res = await skillApi.list()
    allSkills.value = res.data || []
  } catch (e) {
    ElMessage.error(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

const loadMarketSkills = async () => {
  marketLoading.value = true
  try {
    const res = await skillApi.systemList()
    marketSkills.value = res.data || []
  } catch (e) {
    ElMessage.error(e?.message || '加载技能市场失败')
  } finally {
    marketLoading.value = false
  }
}

const installSkill = async (skill) => {
  try {
    await ElMessageBox.confirm(
      `确定安装技能「${skill.name}」？安装后将创建一份副本到您的技能库，您可自由编辑。`,
      '安装确认',
      { type: 'info' }
    )
  } catch {
    return
  }
  installingId.value = skill.id
  try {
    await skillApi.install(skill.id)
    ElMessage.success('安装成功')
    await loadSkills()
    // 刷新市场状态
    await loadMarketSkills()
  } catch (e) {
    ElMessage.error(e.message || '安装失败')
  } finally {
    installingId.value = null
  }
}

const showCreateDialog = () => {
  isEdit.value = false
  Object.assign(form, createDefaultForm())
  dialogVisible.value = true
}

const editSkill = async (row) => {
  isEdit.value = true
  try {
    const res = await skillApi.detail(row.id)
    const detail = res.data
    Object.assign(form, {
      id: detail.id,
      name: detail.name,
      description: detail.description,
      skillContent: detail.skillContent,
      tags: detail.tags || [],
      applicableRoles: detail.applicableRoles || []
    })
    dialogVisible.value = true
  } catch (e) {
    ElMessage.error(e?.message || '加载技能详情失败')
  }
}

const saveSkill = async () => {
  try {
    await formRef.value?.validate()
  } catch {
    return
  }

  saving.value = true
  try {
    await skillApi.save({
      id: isEdit.value ? form.id : null,
      name: form.name,
      description: form.description,
      skillContent: form.skillContent,
      tags: form.tags,
      applicableRoles: form.applicableRoles
    })
    ElMessage.success(isEdit.value ? '保存成功' : '创建成功')
    dialogVisible.value = false
    loadSkills()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

const deleteSkill = async (id) => {
  try {
    await ElMessageBox.confirm('确定删除该技能？关联的策略将不再使用此技能。', '提示', { type: 'warning' })
    await skillApi.delete(id)
    ElMessage.success('删除成功')
    await loadSkills()
    // 同步刷新市场卡片状态（删除后可能从已安装变为未安装）
    if (marketSkills.value.length > 0) {
      await loadMarketSkills()
    }
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(e.message || '删除失败')
  }
}

const resetForm = () => {
  Object.assign(form, createDefaultForm())
  formRef.value?.clearValidate()
}

// ==================== 版本历史 ====================

const historyDrawerVisible = ref(false)
const historySkillId = ref(null)
const historySkillName = ref('')
const historyList = ref([])
const historyLoading = ref(false)

const versionPreviewVisible = ref(false)
const previewVersion = ref(null)
const previewLoading = ref(false)

const openHistory = async (row) => {
  historySkillId.value = row.id
  historySkillName.value = row.name
  historyDrawerVisible.value = true
  historyLoading.value = true
  try {
    const res = await skillApi.history(row.id)
    historyList.value = res.data || []
  } catch (e) {
    ElMessage.error(e?.message || '加载历史版本失败')
  } finally {
    historyLoading.value = false
  }
}

const viewVersion = async (item) => {
  previewLoading.value = true
  versionPreviewVisible.value = true
  previewVersion.value = null
  try {
    const res = await skillApi.historyDetail(historySkillId.value, item.version)
    previewVersion.value = res.data
  } catch (e) {
    ElMessage.error(e?.message || '加载版本详情失败')
  } finally {
    previewLoading.value = false
  }
}

const rollbackVersion = async (item) => {
  try {
    await ElMessageBox.confirm(
      `确定回滚到 v${item.version}？当前版本将被保存为历史记录，回滚后的内容将作为新版本。`,
      '版本回滚确认',
      { type: 'warning' }
    )
  } catch { return }

  try {
    await skillApi.rollback(historySkillId.value, item.version)
    ElMessage.success('回滚成功')
    versionPreviewVisible.value = false
    await Promise.all([
      openHistory({ id: historySkillId.value, name: historySkillName.value }),
      loadSkills()
    ])
  } catch (e) {
    ElMessage.error(e?.message || '回滚失败')
  }
}

const rollbackFromPreview = () => {
  if (!previewVersion.value) return
  rollbackVersion(previewVersion.value)
}

// ==================== 使用效果统计 ====================

const statsDrawerVisible = ref(false)
const statsSkillId = ref(null)
const statsSkillName = ref('')
const statsData = ref(null)
const statsLoading = ref(false)
const statsDays = ref(30)

const formatPercent = (rate) => {
  if (rate == null || rate === 0) return '0%'
  return Math.round(rate * 100) + '%'
}

const formatStatsTime = (val) => {
  if (!val) return '-'
  return dayjs(val).format('MM-DD HH:mm')
}

const openStats = async (row) => {
  statsSkillId.value = row.id
  statsSkillName.value = row.name
  statsDrawerVisible.value = true
  await loadStats()
}

const handleSkillAction = (command, skill) => {
  if (command === 'edit') {
    editSkill(skill)
  } else if (command === 'history') {
    openHistory(skill)
  } else if (command === 'stats') {
    openStats(skill)
  } else if (command === 'delete') {
    deleteSkill(skill.id)
  }
}

const loadStats = async () => {
  if (!statsSkillId.value) return
  statsLoading.value = true
  statsData.value = null
  try {
    const res = await skillApi.usageStats(statsSkillId.value, statsDays.value)
    statsData.value = res.data
  } catch (e) {
    ElMessage.error(e?.message || '加载统计数据失败')
  } finally {
    statsLoading.value = false
  }
}

const insertTemplate = async () => {
  if (form.skillContent && form.skillContent.trim()) {
    try {
      await ElMessageBox.confirm(
        '当前编辑器有内容，插入模板将覆盖已有内容。是否继续？',
        '插入模板',
        { type: 'warning' }
      )
    } catch {
      return
    }
  }
  try {
    const res = await skillApi.getTemplate()
    form.skillContent = res.data.template
    ElMessage.success('模板已插入')
  } catch (e) {
    ElMessage.error(e?.message || '获取模板失败')
  }
}

const checkFormat = async () => {
  if (!form.skillContent?.trim()) {
    ElMessage.warning('请先输入技能内容')
    return
  }
  try {
    const res = await skillApi.validateTemplate(form.skillContent)
    const result = res.data
    if (result.allSectionsPresent) {
      ElMessageBox.alert('所有必备章节已包含，格式检查通过。', '格式检查结果', {
        type: 'success',
        confirmButtonText: '好的'
      })
    } else {
      const lines = ['格式检查未通过，以下必备章节缺失：']
      result.missingSections.forEach(s => lines.push(`  • ${s}`))
      if (result.suggestions?.length) {
        lines.push('')
        result.suggestions.forEach(s => lines.push(`💡 ${s}`))
      }
      ElMessageBox.alert(lines.join('\n'), '格式检查结果', {
        type: 'warning',
        confirmButtonText: '知道了'
      })
    }
  } catch (e) {
    ElMessage.error(e?.message || '格式检查失败')
  }
}

watch(activeTab, (tab) => {
  if (tab === 'market') {
    loadMarketSkills()
  }
})

onMounted(() => {
  loadSkills()
})
</script>

<style scoped>
.skill-content-pre {
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 13px;
  line-height: 1.7;
  color: var(--text-primary);
  background: var(--bg-tertiary);
  padding: 12px 16px;
  border-radius: var(--radius-md, 8px);
  margin: 0;
  max-height: 400px;
  overflow-y: auto;
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}

.card-header > span:first-child {
  font-weight: 600;
  white-space: nowrap;
}

.card-header-actions {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}

.header-tip {
  font-size: 13px;
  color: var(--text-secondary);
}

.user-skill-list {
  display: none;
}

.user-skill-list-main {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.user-skill-name {
  min-width: 0;
  overflow-wrap: anywhere;
  color: var(--text-primary);
  font-size: 15px;
  font-weight: 600;
}

.user-skill-description {
  display: -webkit-box;
  overflow: hidden;
  margin: 7px 0 0;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.6;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.user-skill-section {
  display: grid;
  grid-template-columns: 72px minmax(0, 1fr);
  gap: 10px;
  margin-top: 11px;
}

.user-skill-section-label {
  color: var(--text-tertiary);
  font-size: 12px;
  line-height: 24px;
}

.user-skill-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  min-width: 0;
}

.user-skill-list-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 12px;
  margin-top: 11px;
  color: var(--text-tertiary);
  font-size: 12px;
}

.user-skill-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
}

/* 修复 ElMessageBox 确认框按钮样式 */
:deep(.el-message-box__btns) {
  display: flex;
  gap: 12px;
  justify-content: flex-end;
}

:deep(.el-message-box__btns .el-button) {
  border-radius: 6px;
  font-weight: 500;
}

:deep(.el-message-box__btns .el-button:not(.el-button--primary)) {
  background: var(--bg-secondary);
  border-color: var(--border-primary);
  color: var(--text-primary);
}

:deep(.el-message-box__btns .el-button:not(.el-button--primary):hover) {
  background: var(--bg-tertiary);
  border-color: var(--border-primary);
}

:deep(.el-message-box__btns .el-button--primary) {
  background: var(--primary, #00c0a5);
  border-color: var(--primary, #00c0a5);
  color: #fff;
}

:deep(.el-message-box__btns .el-button--primary:hover) {
  background: var(--primary-hover);
  border-color: var(--primary-hover);
}

.dash-text {
  color: var(--text-tertiary);
  font-size: 13px;
}

.skill-editor-wrap {
  width: 100%;
}

.skill-editor-toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 8px;
}

.skill-editor {
  border: 1px solid var(--border-primary);
  border-radius: var(--radius-md);
  overflow: hidden;
  transition: var(--transition-theme);
}

:deep(.skill-editor .cm-editor) {
  min-height: 320px;
  font-size: 13px;
  font-family: "SFMono-Regular", "Roboto Mono", "Menlo", "Monaco", "Consolas", monospace;
}

:deep(.skill-editor .cm-gutters) {
  background: var(--bg-tertiary);
  border-right: 1px solid var(--border-secondary);
}

/* 技能市场卡片 */
.market-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 16px;
}

.market-card {
  border: 1px solid var(--glass-border);
  border-radius: 12px;
  padding: 16px;
  background: var(--glass-bg);
  box-shadow: var(--glass-shadow);
  transition: var(--transition-theme), box-shadow 0.2s ease, transform 0.15s ease;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.market-card:hover {
  border-color: var(--border-primary);
  box-shadow: var(--shadow-md);
  transform: translateY(-1px);
}

.market-card.is-installed {
  background: var(--bg-tertiary);
}

.market-card-header {
  display: flex;
  gap: 8px;
  align-items: center;
}

.market-card-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--text-primary);
}

.market-card-desc {
  margin: 0;
  font-size: 13px;
  color: var(--text-secondary);
  flex: 1;
  line-height: 1.5;
}

.market-card-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.market-card-roles {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.form-item-tip {
  font-size: 12px;
  color: var(--text-tertiary);
  line-height: 1.5;
  margin-top: 4px;
}

.market-card-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 4px;
}

.market-card-version {
  font-size: 12px;
  color: var(--text-tertiary);
}

/* 版本历史 */
.history-drawer {
  padding: 0 4px;
}

.history-item {
  padding: 4px 0;
}

.history-item-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.history-version-tag {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  font-family: "SFMono-Regular", "Roboto Mono", monospace;
}

.history-item-desc {
  margin: 0;
  font-size: 13px;
  color: var(--text-secondary);
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.history-item-actions {
  margin-top: 6px;
  display: flex;
  gap: 12px;
}

.version-preview {
  padding: 4px 0;
}

.version-preview-content {
  margin-top: 16px;
}

.version-preview-content-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

/* 使用效果统计 */
.stats-drawer {
  padding: 0 4px;
}

.stats-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 20px;
}

.stats-toolbar-label {
  font-size: 13px;
  color: var(--text-secondary);
  white-space: nowrap;
}

.stats-cards {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 12px;
  margin-bottom: 24px;
}

.stats-card {
  border: 1px solid var(--glass-border);
  border-radius: 10px;
  padding: 14px 12px;
  background: var(--glass-bg);
  text-align: center;
}

.stats-card-value {
  font-size: 22px;
  font-weight: 700;
  color: var(--text-primary);
  line-height: 1.3;
}

.stats-card-label {
  font-size: 12px;
  color: var(--text-secondary);
  margin-top: 4px;
}

.stats-card-hint {
  font-size: 11px;
  color: var(--text-tertiary);
  margin-top: 2px;
}

.stats-section {
  margin-bottom: 24px;
}

.stats-section-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  margin: 0 0 10px 0;
}

.stats-reasons {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.stats-reason-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border-radius: 6px;
  background: var(--bg-tertiary);
  font-size: 13px;
}

.stats-reason-label {
  color: var(--text-primary);
}

.stats-reason-count {
  color: var(--text-secondary);
}

.text-muted {
  color: var(--text-tertiary);
  font-size: 13px;
}

.text-danger {
  color: var(--el-color-danger, #f56c6c);
  font-size: 13px;
}

@media (max-width: 1180px) {
  .skill-table {
    display: none;
  }

  .user-skill-list {
    display: flex;
    flex-direction: column;
    border-top: 1px solid var(--border-secondary);
  }

  .user-skill-list-item {
    padding: 14px 0;
    border-bottom: 1px solid var(--border-secondary);
  }
}

@media (max-width: 640px) {
  .card-header {
    align-items: flex-start;
    flex-wrap: wrap;
  }

  .card-header-actions {
    width: 100%;
  }

  .card-header-actions :deep(.el-button) {
    flex: 1 1 120px;
    min-width: 0;
  }

  .user-skill-section {
    grid-template-columns: 1fr;
    gap: 4px;
  }

  .user-skill-section-label {
    line-height: 1.5;
  }

  .user-skill-actions {
    justify-content: flex-start;
  }
}
</style>
