<template>
  <div class="page-container">
    <PageHeader title="分析策略" subtitle="管理分析策略与各角色的提示词模板。" />
    <el-tabs v-model="activeTab">
      <el-tab-pane label="策略管理" name="strategy">
        <el-card :body-style="{ padding: '16px' }">
          <template #header>
            <div class="card-header">
              <span class="text-muted">选择或维护研究策略</span>
              <el-button type="primary" @click="showCreateDialog">新建策略</el-button>
            </div>
          </template>

          <div class="strategy-mobile">
            <article v-for="row in strategies" :key="row.id" class="strategy-mobile-card">
              <strong>{{ row.name }}</strong><p>{{ row.description || '暂无说明' }}</p>
              <div><el-tag size="small">{{ row.analysisMode === 'DEBATE' ? '辩论' : '流水线' }}</el-tag> <el-tag v-if="row.isDefault" type="success" size="small">默认</el-tag> <span>{{ row.searchProvider || 'BOCHA' }} · 技能 {{ row.skillCount ?? '—' }}</span></div>
              <el-button text type="primary" @click="editStrategy(row)">编辑</el-button><el-button text type="danger" @click="deleteStrategy(row.id)">删除</el-button>
            </article><el-empty v-if="!strategies.length" description="暂无策略" :image-size="64" />
          </div>
          <el-table class="strategy-desktop" :data="strategies" style="width: 100%">
            <el-table-column prop="name" label="策略名称" />
            <el-table-column prop="description" label="描述" />
            <el-table-column prop="analysisMode" label="分析模式" width="120" align="center" header-align="center">
              <template #default="{ row }">
                <el-tag :type="row.analysisMode === 'DEBATE' ? 'warning' : undefined" size="small">
                  {{ row.analysisMode === 'PIPELINE' ? '流水线' : '辩论' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="searchProvider" label="搜索源" width="110" align="center" header-align="center">
              <template #default="{ row }">
                <el-tag size="small" type="info">{{ row.searchProvider || 'BOCHA' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="isDefault" label="默认" width="80" align="center" header-align="center">
              <template #default="{ row }">
                <el-tag v-if="row.isDefault" type="success" size="small">是</el-tag>
                <span v-else class="dash-text">-</span>
              </template>
            </el-table-column>
            <el-table-column label="技能" min-width="120">
              <template #default="{ row }">
                <span class="dash-text">{{ row.skillCount ?? '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="150">
              <template #default="{ row }">
                <el-button link @click="editStrategy(row)">编辑</el-button>
                <el-button link type="danger" @click="deleteStrategy(row.id)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="提示词管理" name="prompt">
        <el-card :body-style="{ padding: '16px' }">
          <template #header>
            <div class="card-header">
              <span>角色与版本</span>
              <div class="prompt-actions">
                <el-select v-model="selectedRole" style="width: 220px" @change="loadPromptTemplates">
                  <el-option v-for="role in promptRoles" :key="role.value" :label="role.label" :value="role.value" />
                </el-select>
                <el-button type="primary" :loading="savingPrompt" @click="savePromptTemplate">保存为新版本并生效</el-button>
              </div>
            </div>
          </template>

          <div class="prompt-editor-wrap">
            <div class="editor-title-row">
              <span class="editor-title">当前提示词内容</span>
              <span class="char-count">{{ promptContent.length }} 字符</span>
            </div>
            <code-mirror
              v-model="promptContent"
              class="prompt-editor"
              :basic="true"
              :lang="markdownLang"
              :wrap="true"
              placeholder="请输入提示词模板内容"
            />
          </div>

          <el-divider>历史版本</el-divider>
          <el-table :data="promptTemplateList" style="width: 100%">
            <el-table-column prop="version" label="版本" width="90" align="right" header-align="right" />
            <el-table-column prop="name" label="名称" min-width="140">
              <template #default="{ row }">
                <el-input
                  v-if="editingRow === row.version"
                  v-model="editingName"
                  size="small"
                  autofocus
                  @blur="confirmRename(row)"
                  @keyup.enter="confirmRename(row)"
                  @keyup.escape="cancelRename"
                  @click.stop
                />
                <span
                  v-else
                  class="editable-name"
                  @dblclick="startRename(row)"
                >{{ row.name }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="description" label="说明" />
            <el-table-column label="状态" width="100" align="center" header-align="center">
              <template #default="{ row }">
                <el-tag v-if="row.isActive" type="success" size="small">生效中</el-tag>
                <span v-else class="dash-text">未生效</span>
              </template>
            </el-table-column>
            <el-table-column prop="createdAt" label="创建时间" width="190" align="right" header-align="right" />
            <el-table-column label="操作" width="160">
              <template #default="{ row }">
                <el-button
                  link
                  type="primary"
                  :disabled="row.isActive"
                  @click="activatePromptTemplate(row)"
                >
                  设为生效
                </el-button>
                <el-tooltip v-if="row.isActive" content="不能删除当前生效版本" placement="top">
                  <el-button link type="danger" size="small" disabled>删除</el-button>
                </el-tooltip>
                <el-button
                  v-else
                  link
                  type="danger"
                  size="small"
                  @click="deletePromptTemplate(row)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>
    </el-tabs>

    <el-dialog
      v-model="dialogVisible"
      :title="isEdit ? '编辑策略' : '新建策略'"
      width="min(560px, calc(100vw - 24px))"
    >
      <el-form :model="form" label-width="120px">
        <el-form-item label="策略名称">
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="form.description" type="textarea" />
        </el-form-item>
        <el-form-item label="资讯搜索源">
          <el-select v-model="form.searchProvider" style="width: 100%">
            <el-option label="Bocha（默认）" value="BOCHA" />
            <el-option label="Tavily" value="TAVILY" />
            <el-option label="DeepSeek Search" value="DEEPSEEK" />
            <el-option label="自动选择" value="AUTO" />
          </el-select>
          <div class="form-hint">
            选择本策略研究时使用的资讯搜索服务
          </div>
        </el-form-item>
        <el-form-item label="分析模式">
          <el-select v-model="form.analysisMode">
            <el-option label="流水线模式" value="PIPELINE" />
            <el-option label="辩论模式" value="DEBATE" />
          </el-select>
        </el-form-item>
        <el-form-item label="设为默认">
          <el-switch v-model="form.isDefault" />
        </el-form-item>

        <template v-if="form.analysisMode === 'DEBATE'">
          <el-divider content-position="left">辩论配置</el-divider>

          <el-form-item label="辩论模式">
            <el-select v-model="debateConfig.mode" style="width: 100%">
              <el-option label="自动（AUTO）" value="AUTO" />
              <el-option label="对抗式（ADVERSARIAL）" value="ADVERSARIAL" />
              <el-option label="多视角（MULTI_PERSPECTIVE）" value="MULTI_PERSPECTIVE" />
            </el-select>
          </el-form-item>

          <el-form-item label="交叉质疑轮数" class="debate-rounds-item">
            <el-slider
              v-model="debateConfig.rounds"
              :min="1"
              :max="3"
              :step="1"
              show-stops
              :marks="{ 1: '1轮', 2: '2轮', 3: '3轮' }"
              style="width: 100%"
            />
            <div class="form-hint">
              系统会先执行 Round 0 独立立论，再执行 1～3 轮交叉质疑
            </div>
          </el-form-item>

          <el-form-item label="最大输入 Token">
            <el-slider
              v-model="debateConfig.maxInputTokensPerDebater"
              :min="1000"
              :max="12000"
              :step="500"
              show-input
              style="width: 100%"
            />
            <div class="form-hint">
              同时限制系统提示词和用户问题；超限时优先保留研究数据与最近一轮对手观点
            </div>
          </el-form-item>

          <el-form-item label="辩手模型">
            <el-select
              v-model="debateConfig.selectedProviders"
              multiple
              :multiple-limit="3"
              filterable
              placeholder="选择 2~3 个模型作为辩手"
              style="width: 100%"
            >
              <el-option
                v-for="p in availableProviders"
                :key="p.providerId"
                :label="`${p.providerId} (${p.modelName})`"
                :value="p.providerId"
              />
            </el-select>
            <div v-if="providerLoadError" class="debate-hint" role="alert">
              {{ providerLoadError }} <el-button link type="primary" @click="loadProviders">重试</el-button>
            </div>
            <div v-else-if="availableProviders.length < 2" class="form-hint">启用至少两个模型后即可配置辩论策略，请联系管理员。</div>
            <div v-else-if="debateConfig.selectedProviders.length > 0 && debateConfig.selectedProviders.length < 2" class="debate-hint">
              至少需要选择 2 个模型
            </div>
            <div v-else class="form-hint">
              保存时校验 2～3 个不同且已启用的 Provider，并按选择顺序固定辩手槽位
            </div>
          </el-form-item>
        </template>
        <el-form-item label="关联技能">
          <el-select
            v-model="form.skillIds"
            multiple
            filterable
            placeholder="选择要关联的知识技能"
            style="width: 100%"
          >
            <el-option
              v-for="skill in allSkills.filter(s => !s.system)"
              :key="skill.id"
              :label="skill.name"
              :value="skill.id"
            >
              <span>{{ skill.name }}</span>
              <span style="float: right; color: var(--text-tertiary); font-size: 12px">自定义</span>
            </el-option>
          </el-select>
        </el-form-item>

        <el-divider content-position="left">MCP 工具扩展</el-divider>
        <el-form-item label="全策略 MCP">
          <el-select
            v-model="form.mcpServers"
            multiple
            filterable
            placeholder="未选则不加载 MCP 工具"
            style="width: 100%"
            :disabled="mcpServerOptions.length === 0"
          >
            <el-option v-for="s in mcpServerOptions" :key="s.id" :label="s.name" :value="s.id">
              <span>{{ s.name }}</span>
              <span style="float: right; color: var(--text-tertiary); font-size: 12px">{{ s.transport }}</span>
            </el-option>
          </el-select>
          <div v-if="mcpServerOptions.length === 0" class="form-hint">
            还没有 MCP 服务，先到「全局设置 → MCP 服务」新建
          </div>
        </el-form-item>
        <el-form-item label="按角色绑定">
          <div class="role-mcp-block">
            <div v-for="role in mcpAssignableRoles" :key="role.value" class="role-mcp-row">
              <span class="role-mcp-label">{{ role.label }}</span>
              <el-select
                v-model="roleMcpServersLocal[role.value]"
                multiple
                filterable
                clearable
                :placeholder="`不绑定则沿用「全策略 MCP」`"
                style="flex: 1"
              >
                <el-option v-for="s in mcpServerOptions" :key="s.id" :label="s.name" :value="s.id" />
              </el-select>
            </div>
            <div class="form-hint">
              非空时覆盖「全策略 MCP」配置，仅该角色的 Agent 加载这些工具
            </div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingStrategy" @click="saveStrategy">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, watch } from 'vue'
import CodeMirror from 'vue-codemirror6'
import PageHeader from '@/components/PageHeader.vue'
import { markdown } from '@codemirror/lang-markdown'
import { strategyApi } from '@/api/strategy'
import { promptTemplateApi } from '@/api/promptTemplate'
import { skillApi } from '@/api/skill'
import { mcpApi } from '@/api/mcp'

const activeTab = ref('strategy')
const strategies = ref([])
const dialogVisible = ref(false)
const isEdit = ref(false)
const savingPrompt = ref(false)
const selectedRole = ref('RESEARCHER')
const promptTemplateList = ref([])
const promptContent = ref('')
const activePromptContent = ref('')
const markdownLang = markdown()

const promptRoles = [
  { value: 'RESEARCHER', label: '研究员' },
  { value: 'TECHNICAL_ANALYST', label: '技术分析师' },
  { value: 'SENTIMENT_ANALYST', label: '舆情分析师' },
  { value: 'PORTFOLIO_MANAGER', label: '投资经理' },
  { value: 'PORTFOLIO_JUDGE', label: '辩论仲裁' },
  { value: 'DEBATER_INITIAL', label: '辩手首轮' },
  { value: 'DEBATER_REBUTTAL', label: '辩手反驳' },
  { value: 'DEBATER_STANCE_BULLISH', label: '辩手立场·看多' },
  { value: 'DEBATER_STANCE_BEARISH', label: '辩手立场·看空' },
  { value: 'DEBATER_STANCE_NEUTRAL', label: '辩手立场·中性' },
  { value: 'DEBATER_FRAMEWORK_FUNDAMENTAL', label: '辩手框架·基本面' },
  { value: 'DEBATER_FRAMEWORK_MACRO', label: '辩手框架·宏观' },
  { value: 'DEBATER_FRAMEWORK_TECHNICAL', label: '辩手框架·技术面' }
]

const form = reactive({
  id: null,
  name: '',
  description: '',
  analysisMode: 'PIPELINE',
  searchProvider: 'BOCHA',
  isDefault: false,
  skillIds: [],
  mcpServers: [],
  roleMcpServers: {}
})

const mcpServerOptions = ref([])
const roleMcpServersLocal = reactive({})
const mcpAssignableRoles = [
  { value: 'RESEARCHER', label: '研究员' },
  { value: 'TECHNICAL_ANALYST', label: '技术分析师' },
  { value: 'SENTIMENT_ANALYST', label: '舆情分析师' }
]

const loadMcpServers = async () => {
  try {
    const res = await mcpApi.list()
    mcpServerOptions.value = res.data || []
  } catch { /* ignore */ }
}

const resetRoleMcp = () => {
  mcpAssignableRoles.forEach(r => { roleMcpServersLocal[r.value] = [] })
}

const loadRoleMcpFromForm = (map) => {
  resetRoleMcp()
  if (map && typeof map === 'object') {
    Object.entries(map).forEach(([k, v]) => {
      if (Array.isArray(v)) roleMcpServersLocal[k] = [...v]
    })
  }
}

const buildRoleMcpPayload = () => {
  const out = {}
  mcpAssignableRoles.forEach(r => {
    const list = roleMcpServersLocal[r.value]
    if (Array.isArray(list) && list.length > 0) {
      out[r.value] = [...list]
    }
  })
  return out
}

const allSkills = ref([])
const availableProviders = ref([])
const providerLoadError = ref('')

const debateConfig = reactive({
  mode: 'ADVERSARIAL',
  rounds: 1,
  maxInputTokensPerDebater: 4000,
  selectedProviders: []
})

const resetDebateConfig = () => {
  debateConfig.mode = 'ADVERSARIAL'
  debateConfig.rounds = 1
  debateConfig.maxInputTokensPerDebater = 4000
  debateConfig.selectedProviders = []
}

const loadProviders = async () => {
  providerLoadError.value = ''
  try {
    const res = await strategyApi.listDebateProviders()
    availableProviders.value = res.data || []
  } catch (error) {
    availableProviders.value = []
    providerLoadError.value = error?.message || '加载辩手模型失败'
  }
}

const applyDebateConfigToForm = () => {
  if (form.analysisMode === 'DEBATE' && debateConfig.selectedProviders.length >= 2) {
    form.debateConfig = {
      mode: debateConfig.mode,
      rounds: debateConfig.rounds,
      maxInputTokensPerDebater: debateConfig.maxInputTokensPerDebater,
      debaterModels: debateConfig.selectedProviders.map(providerId => ({ providerId, label: providerId }))
    }
  } else {
    delete form.debateConfig
  }
}

const loadDebateConfigFromStrategy = (config) => {
  if (!config) {
    resetDebateConfig()
    return
  }
  debateConfig.mode = config.mode || 'ADVERSARIAL'
  debateConfig.rounds = config.rounds || 1
  debateConfig.maxInputTokensPerDebater = config.maxInputTokensPerDebater || 4000
  debateConfig.selectedProviders = (config.debaterModels || [])
    .map(m => m?.providerId)
    .filter(Boolean)
}

const loadStrategies = async () => {
  try {
    const res = await strategyApi.list()
    strategies.value = res.data || []
  } catch (e) {
    ElMessage.error(e?.message || '加载失败')
  }
}

const loadAllSkills = async () => {
  try {
    const res = await skillApi.list()
    allSkills.value = res.data || []
  } catch { /* ignore */ }
}

const showCreateDialog = async () => {
  isEdit.value = false
  Object.assign(form, { id: null, name: '', description: '', analysisMode: 'PIPELINE', searchProvider: 'BOCHA', isDefault: false, skillIds: [], debateConfig: null, mcpServers: [], roleMcpServers: {} })
  resetDebateConfig()
  resetRoleMcp()
  await Promise.all([loadAllSkills(), loadProviders(), loadMcpServers()])
  dialogVisible.value = true
}

const editStrategy = async (strategy) => {
  isEdit.value = true
  await Promise.all([loadAllSkills(), loadProviders(), loadMcpServers()])
  Object.assign(form, { ...strategy, skillIds: [] })
  form.searchProvider = strategy.searchProvider || 'BOCHA'
  form.mcpServers = Array.isArray(strategy.mcpServers) ? [...strategy.mcpServers] : []
  loadRoleMcpFromForm(strategy.roleMcpServers)
  loadDebateConfigFromStrategy(strategy.debateConfig)
  try {
    const res = await skillApi.strategySkillList(strategy.id)
    form.skillIds = res.data || []
  } catch { /* ignore */ }
  dialogVisible.value = true
}

const savingStrategy = ref(false)
const saveStrategy = async () => {
  if (savingStrategy.value) return
  savingStrategy.value = true
  try {
    if (form.analysisMode === 'DEBATE' && debateConfig.selectedProviders.length === 1) {
      ElMessage.warning('辩论模式至少需要选择 2 个模型，或不指定模型以使用默认可用模型')
      return
    }
    applyDebateConfigToForm()
    form.roleMcpServers = buildRoleMcpPayload()
    let strategyId = form.id
    if (isEdit.value) {
      await strategyApi.update(form.id, form)
    } else {
      const res = await strategyApi.create(form)
      strategyId = res.data?.id
    }
    if (strategyId) {
      await skillApi.bindStrategy(strategyId, form.skillIds)
    }
    ElMessage.success('保存成功')
    dialogVisible.value = false
    loadStrategies()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    savingStrategy.value = false
  }
}

const deleteStrategy = async (id) => {
  try {
    await ElMessageBox.confirm('确定删除该策略？', '提示', { type: 'warning' })
    await strategyApi.delete(id)
    ElMessage.success('删除成功')
    loadStrategies()
  } catch (e) {
    if (e !== 'cancel') {
      ElMessage.error(e?.message || '删除失败')
    }
  }
}

const loadPromptTemplates = async () => {
  try {
    const [listRes, activeRes] = await Promise.all([
      promptTemplateApi.list(selectedRole.value),
      promptTemplateApi.active(selectedRole.value)
    ])
    promptTemplateList.value = listRes.data || []
    promptContent.value = activeRes.data?.content || ''
    activePromptContent.value = promptContent.value
  } catch (e) {
    ElMessage.error(e?.message || '加载提示词失败')
  }
}

const savePromptTemplate = async () => {
  if (!promptContent.value.trim()) {
    ElMessage.warning('提示词内容不能为空')
    return
  }
  if (promptContent.value === activePromptContent.value) {
    ElMessage.info('内容未变动，无需保存')
    return
  }
  savingPrompt.value = true
  try {
    await promptTemplateApi.createVersion({
      agentRole: selectedRole.value,
      name: `${selectedRole.value} 模板`,
      content: promptContent.value,
      description: '前端管理台创建',
      activateNow: true
    })
    ElMessage.success('提示词已保存并生效')
    await loadPromptTemplates()
  } catch (e) {
    ElMessage.error(e?.message || '保存提示词失败')
  } finally {
    savingPrompt.value = false
  }
}

const activatePromptTemplate = async (row) => {
  try {
    await promptTemplateApi.activateVersion(selectedRole.value, row.version)
    ElMessage.success('已切换到该版本')
    await loadPromptTemplates()
  } catch (e) {
    ElMessage.error(e?.message || '切换版本失败')
  }
}

const editingRow = ref(null)
const editingName = ref('')

const startRename = (row) => {
  editingRow.value = row.version
  editingName.value = row.name
}

const cancelRename = () => {
  editingRow.value = null
  editingName.value = ''
}

const confirmRename = async (row) => {
  if (editingRow.value === null) return
  const newName = editingName.value.trim()
  cancelRename()
  if (!newName) {
    ElMessage.warning('名称不能为空')
    return
  }
  if (newName === row.name) {
    return
  }
  try {
    await promptTemplateApi.renameTemplate(selectedRole.value, row.version, newName)
    row.name = newName
    ElMessage.success('重命名成功')
  } catch (e) {
    ElMessage.error(e?.message || '重命名失败')
  }
}

const deletePromptTemplate = async (row) => {
  try {
    await ElMessageBox.confirm(
      `确定删除版本 ${row.version}「${row.name}」？此操作不可恢复。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
    await promptTemplateApi.deleteTemplate(selectedRole.value, row.version)
    ElMessage.success('删除成功')
    await loadPromptTemplates()
  } catch (e) {
    if (e !== 'cancel') {
      ElMessage.error(e?.message || '删除失败')
    }
  }
}

watch(activeTab, async (tab) => {
  if (tab === 'prompt') {
    await loadPromptTemplates()
  }
})

onMounted(async () => {
  await loadStrategies()
})
</script>

<style scoped>
.prompt-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.prompt-editor-wrap {
  margin-bottom: 10px;
}

.editor-title-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}

.editor-title {
  font-size: 13px;
  color: var(--text-secondary);
  font-weight: 500;
}

.char-count {
  font-size: 12px;
  color: var(--text-tertiary);
}

.prompt-editor {
  border: 1px solid var(--border-primary);
  border-radius: var(--radius-md);
  overflow: hidden;
  transition: var(--transition-theme);
}

:deep(.prompt-editor .cm-editor) {
  min-height: 360px;
  font-size: 13px;
  font-family: "SFMono-Regular", "Roboto Mono", "Menlo", "Monaco", "Consolas", monospace;
}

:deep(.prompt-editor .cm-gutters) {
  background: var(--bg-tertiary);
  border-right: 1px solid var(--border-secondary);
}

:deep(.el-table .cell) {
  color: var(--text-primary);
}

:deep(.el-table .el-table__cell) {
  padding: 6px 0;
}

:deep(.el-table .el-table__header .el-table__cell) {
  padding: 8px 0;
}

.dash-text {
  color: var(--text-tertiary);
  font-size: 13px;
}

.editable-name {
  cursor: pointer;
  padding: 2px 4px;
  border-radius: 3px;
  transition: background-color 0.2s;
}

.editable-name:hover {
  background-color: var(--bg-tertiary, #f0f0f0);
}

.debate-hint {
  font-size: 12px;
  color: var(--el-color-warning);
  margin-top: 4px;
}

.form-hint {
  font-size: 12px;
  color: var(--text-tertiary);
  margin-top: 4px;
}

.debate-rounds-item .form-hint {
  width: 100%;
  margin-top: 24px;
}

.role-mcp-block {
  width: 100%;
}

.role-mcp-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.role-mcp-label {
  width: 88px;
  font-size: 13px;
  color: var(--text-secondary);
  flex-shrink: 0;
}
.strategy-mobile { display:none; }
.strategy-mobile-card { padding:12px 0; border-bottom:1px solid var(--border-primary); font-size:13px; overflow-wrap:anywhere; }
.strategy-mobile-card p { color:var(--text-secondary); margin:8px 0; }
@media(max-width:768px) { .strategy-mobile { display:block; } .strategy-desktop { display:none; } .prompt-actions { flex-wrap:wrap; } }
</style>
