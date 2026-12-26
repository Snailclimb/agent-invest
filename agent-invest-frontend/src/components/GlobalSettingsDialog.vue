<template>
  <el-dialog
    :model-value="modelValue"
    title="全局设置"
    width="min(980px, calc(100vw - 24px))"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
    @opened="loadAllConfigs"
  >
    <el-select v-model="activeTab" aria-label="设置分组" class="settings-mobile-nav">
      <el-option v-for="tab in settingsTabs" :key="tab.value" :label="tab.label" :value="tab.value" />
    </el-select>
    <el-tabs v-model="activeTab" class="settings-tabs">
      <el-tab-pane label="外观" name="appearance">
        <div class="settings-section">
          <div class="setting-row">
            <div>
              <div class="setting-title">界面主题</div>
              <div class="setting-desc">设置明暗模式，或跟随系统自动切换</div>
            </div>
            <div class="theme-switcher" role="radiogroup" aria-label="界面主题">
              <button
                class="theme-option"
                :class="{ active: currentTheme === 'light' }"
                role="radio"
                :aria-checked="currentTheme === 'light'"
                @click="setTheme('light')"
              >
                <Icon icon="mdi:weather-sunny" :width="20" :height="20" />
                <span>浅色</span>
              </button>
              <button
                class="theme-option"
                :class="{ active: currentTheme === 'dark' }"
                role="radio"
                :aria-checked="currentTheme === 'dark'"
                @click="setTheme('dark')"
              >
                <Icon icon="mdi:weather-night" :width="20" :height="20" />
                <span>深色</span>
              </button>
              <button
                class="theme-option"
                :class="{ active: !currentTheme || currentTheme === 'system' }"
                role="radio"
                :aria-checked="!currentTheme || currentTheme === 'system'"
                @click="setTheme('system')"
              >
                <Icon icon="mdi:monitor" :width="20" :height="20" />
                <span>跟随系统</span>
              </button>
            </div>
          </div>
        </div>
      </el-tab-pane>

     <el-tab-pane label="模型配置" name="model">
        <div class="tab-header">
          <span>已配置的 LLM 供应商</span>
          <el-button size="small" type="primary" @click="openAddProviderDialog">+ 添加模型</el-button>
        </div>
        <div v-loading="modelConfigLoading">
          <div v-if="modelConfigs.length === 0" class="empty-hint">
            暂无配置，点击右上角"添加模型"开始接入 AI 供应商
          </div>
          <div v-for="row in modelConfigs" :key="row.providerId" class="provider-card">
            <div class="provider-card-left">
              <div class="provider-logo">
                <Icon :icon="getProviderIcon(row.providerId) || 'mdi:help-circle-outline'" :width="22" :height="22" />
              </div>
              <div class="provider-info">
                <div class="provider-name">{{ row.providerName || row.providerId }}</div>
                <div class="provider-model">{{ row.modelName }}</div>
                <div class="provider-url">{{ row.baseUrl }}</div>
              </div>
            </div>
            <div class="provider-card-right">
              <el-space wrap>
                <el-tag
                  :type="row.active ? 'success' : 'info'"
                  size="small"
                  class="provider-status-tag"
                  :class="{ 'is-toggling': togglingProviderId === row.providerId }"
                  role="button"
                  tabindex="0"
                  :title="row.active ? '点击停用' : '点击启用'"
                  @click.stop="toggleProviderActive(row)"
                  @keydown.enter.prevent="toggleProviderActive(row)"
                  @keydown.space.prevent="toggleProviderActive(row)"
                >
                  {{ row.active ? '已启用' : '已停用' }}
                </el-tag>
                <el-tag :type="row.apiKeyConfigured ? 'success' : 'warning'" size="small">
                  {{ row.apiKeyConfigured ? 'Key ✓' : '未配 Key' }}
                </el-tag>
                <el-button
                  size="small"
                  :loading="testingProviderId === row.providerId"
                  @click="testProviderConnection(row)"
                >测试</el-button>
                <el-button size="small" @click="openEditProviderDialog(row)">编辑</el-button>
                <el-button size="small" type="danger" @click="deleteProviderConfig(row)">删除</el-button>
              </el-space>
            </div>
          </div>
        </div>
        <div class="usage-quality-panel" v-loading="usageQualityLoading">
          <div class="usage-quality-header">
            <div>
              <div class="setting-title">近 {{ usageQualityDays }} 天调用质量</div>
              <div class="setting-desc">按供应商、模型和角色汇总，包含历史角色汇总与逻辑调用；记录数不等于底层请求数。</div>
            </div>
            <div class="usage-quality-actions">
              <el-segmented
                v-model="usageQualityDays"
                :options="usageQualityDayOptions"
                size="small"
                @change="loadUsageQuality"
              />
              <el-button size="small" @click="loadUsageQuality">刷新</el-button>
            </div>
          </div>
          <el-alert
            v-if="usageQualityRows.some(hasUnknownUsage)"
            title="存在用量不完整的记录：Token 仅展示已记录部分，未知费用不计为零。"
            type="warning"
            :closable="false"
            show-icon
          />
          <div
            v-if="!usageQualityLoading && usageQualityRows.length > 0"
            class="usage-quality-summary"
          >
            <div class="usage-metric">
              <Icon icon="mdi:counter" :width="18" :height="18" />
              <div>
                <div class="usage-metric-value">{{ formatTokens(usageDashboardSummary.callCount) }}</div>
                <div class="usage-metric-label">记录总量</div>
              </div>
            </div>
            <div class="usage-metric">
              <Icon icon="mdi:check-circle-outline" :width="18" :height="18" />
              <div>
                <div class="usage-metric-value">{{ formatUsageRate(usageDashboardSummary.successRate) }}</div>
                <div class="usage-metric-label">成功率</div>
              </div>
            </div>
            <div class="usage-metric">
              <Icon icon="mdi:timer-outline" :width="18" :height="18" />
              <div>
                <div class="usage-metric-value">{{ formatDuration(usageDashboardSummary.avgDurationMs) }}</div>
                <div class="usage-metric-label">平均耗时</div>
              </div>
            </div>
            <div class="usage-metric">
              <Icon icon="mdi:cash-multiple" :width="18" :height="18" />
              <div>
                <div class="usage-metric-value">{{ formatCost(usageDashboardSummary.costEstimate) }}</div>
                <div class="usage-metric-label">估算成本</div>
              </div>
            </div>
            <div class="usage-metric">
              <Icon icon="mdi:chart-donut" :width="18" :height="18" />
              <div>
                <div class="usage-metric-value">{{ formatUsageRate(usageDashboardSummary.providerUsageRate) }}</div>
                <div class="usage-metric-label">原生 usage</div>
              </div>
            </div>
            <div class="usage-metric">
              <Icon icon="mdi:swap-horizontal" :width="18" :height="18" />
              <div>
                <div class="usage-metric-value">{{ usageDashboardSummary.fallbackCount }}</div>
                <div class="usage-metric-label">回退次数</div>
              </div>
            </div>
          </div>
          <div
            v-if="!usageQualityLoading && usageQualityRiskRows.length > 0"
            class="usage-quality-alerts"
          >
            <el-tag
              v-for="row in usageQualityRiskRows"
              :key="`${row.providerId}-${row.modelName}-${row.agentRole}`"
              :type="usageRiskTagType(row)"
              effect="plain"
              size="small"
            >
              {{ row.providerId || 'unknown' }} / {{ row.agentRole || 'unknown' }}
              · 失败 {{ formatUsageRate(rowFailureRate(row)) }}
              · 回退 {{ row.fallbackCount || 0 }}
            </el-tag>
          </div>
          <el-empty
            v-if="!usageQualityLoading && usageQualityRows.length === 0"
            description="暂无调用日志"
            :image-size="64"
          />
          <el-table v-else :data="usageQualityRows" size="small" border>
            <el-table-column prop="providerId" label="供应商" min-width="110" />
            <el-table-column prop="modelName" label="模型" min-width="140" show-overflow-tooltip />
            <el-table-column prop="agentRole" label="角色" min-width="120" />
            <el-table-column prop="callCount" label="记录" width="70" align="right" />
            <el-table-column label="成功率" width="90" align="right">
              <template #default="{ row }">
                <el-tag :type="usageSuccessTagType(row)" size="small">
                  {{ formatUsageRate(row.successRate) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="failureCount" label="失败" width="70" align="right" />
            <el-table-column label="平均耗时" width="96" align="right">
              <template #default="{ row }">{{ formatDuration(row.avgDurationMs) }}</template>
            </el-table-column>
            <el-table-column prop="fallbackCount" label="回退" width="70" align="right" />
            <el-table-column label="来源" width="86" align="center">
              <template #default="{ row }">
                <el-tag :type="usageMethodTagType(row)" size="small">
                  {{ formatUsageMethod(row) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="Token" width="118" align="right">
              <template #default="{ row }">
                <div>{{ formatTokens(totalTokens(row)) }}{{ hasUnknownUsage(row) ? '（部分）' : '' }}</div>
                <div class="usage-token-split">
                  {{ formatTokens(row.inputTokens) }} / {{ formatTokens(row.outputTokens) }}
                </div>
              </template>
            </el-table-column>
            <el-table-column label="成本" width="96" align="right">
              <template #default="{ row }">{{ formatCost(row.costEstimate) }}</template>
            </el-table-column>
          </el-table>
        </div>
	      </el-tab-pane>

	      <el-tab-pane label="搜索配置" name="search">
	        <div v-loading="searchConfigLoading" class="mcp-settings">
	          <el-alert
	            type="info"
	            show-icon
	            :closable="false"
	            title="search_stock_news 工具保持不变；这里配置全局默认搜索源和 API Key，策略中可覆盖具体 Provider。"
	          />
	          <div class="memory-row">
	            <div>
	              <div class="setting-title">启用资讯搜索</div>
	              <div class="setting-desc">关闭后 Agent 调用资讯搜索工具会直接返回未启用提示</div>
	            </div>
	            <el-switch v-model="searchConfig.enabled" />
	          </div>

	          <div class="memory-block">
	            <div class="setting-title">默认搜索源</div>
	            <el-select v-model="searchConfig.defaultProvider" style="width: 240px">
	              <el-option label="Bocha（默认）" value="BOCHA" />
	              <el-option label="Tavily" value="TAVILY" />
	              <el-option label="DeepSeek Search" value="DEEPSEEK" />
	              <el-option label="Auto（优先 Tavily）" value="AUTO" />
	            </el-select>
	            <div class="setting-desc" style="margin-top:4px">仅当策略未指定搜索源时使用</div>
	          </div>

	          <div class="search-provider-grid">
	            <div class="search-provider-card">
	              <div class="search-provider-card-header">
	                <div>
	                  <div class="setting-title">Bocha</div>
	                  <div class="setting-desc">兼容当前内置新闻搜索</div>
	                </div>
	                <el-tag :type="searchConfig.bochaApiKeyConfigured ? 'success' : 'warning'" size="small">
	                  {{ searchConfig.bochaApiKeyConfigured ? 'Key 已配置' : '未配 Key' }}
	                </el-tag>
	              </div>
	              <el-input
	                v-model="searchConfig.bochaApiKey"
	                type="password"
	                show-password
	                :placeholder="searchConfig.bochaApiKeyConfigured ? '已配置，留空不修改' : 'Bocha API Key'"
	              />
	              <el-input
	                v-model="searchConfig.bochaBaseUrl"
	                placeholder="https://api.bocha.cn"
	                style="margin-top:8px"
	              />
	              <el-button
	                size="small"
	                style="margin-top:8px"
	                :loading="testingSearchProvider === 'BOCHA'"
	                @click="testSearchProvider('BOCHA')"
	              >测试 Bocha</el-button>
	            </div>

	            <div class="search-provider-card">
	              <div class="search-provider-card-header">
	                <div>
	                  <div class="setting-title">Tavily</div>
	                  <div class="setting-desc">适合通用 Web/财经资讯检索</div>
	                </div>
	                <el-tag :type="searchConfig.tavilyApiKeyConfigured ? 'success' : 'warning'" size="small">
	                  {{ searchConfig.tavilyApiKeyConfigured ? 'Key 已配置' : '未配 Key' }}
	                </el-tag>
	              </div>
	              <el-input
	                v-model="searchConfig.tavilyApiKey"
	                type="password"
	                show-password
	                :placeholder="searchConfig.tavilyApiKeyConfigured ? '已配置，留空不修改' : 'Tavily API Key'"
	              />
	              <el-input
	                v-model="searchConfig.tavilyBaseUrl"
	                placeholder="https://api.tavily.com"
	                style="margin-top:8px"
	              />
	              <el-select
	                v-model="searchConfig.tavilySearchDepth"
	                style="width: 100%; margin-top:8px"
	              >
	                <el-option label="basic" value="basic" />
	                <el-option label="advanced" value="advanced" />
	                <el-option label="fast" value="fast" />
	                <el-option label="ultra-fast" value="ultra-fast" />
	              </el-select>
	              <el-button
	                size="small"
	                style="margin-top:8px"
	                :loading="testingSearchProvider === 'TAVILY'"
	                @click="testSearchProvider('TAVILY')"
	              >测试 Tavily</el-button>
	            </div>

	            <div class="search-provider-card">
	              <div class="search-provider-card-header">
	                <div>
	                  <div class="setting-title">DeepSeek Search</div>
	                  <div class="setting-desc">独立网页搜索，凭据与模型配置分别保存</div>
	                </div>
	                <el-tag :type="searchConfig.deepseekApiKeyConfigured ? 'success' : 'warning'" size="small">
	                  {{ searchConfig.deepseekApiKeyConfigured ? 'Key 已配置' : '未配 Key' }}
	                </el-tag>
	              </div>
	              <el-input
	                v-model="searchConfig.deepseekApiKey"
	                type="password"
	                show-password
	                :placeholder="searchConfig.deepseekApiKeyConfigured ? '已配置，留空不修改' : 'DeepSeek Search API Key'"
	              />
	              <el-button
	                size="small"
	                style="margin-top:8px"
	                :loading="testingSearchProvider === 'DEEPSEEK'"
	                @click="testSearchProvider('DEEPSEEK')"
	              >测试 DeepSeek Search</el-button>
	            </div>
	          </div>

	          <div class="memory-block">
	            <div class="setting-title">请求参数</div>
	            <div class="search-number-row">
	              <label>
	                <span class="setting-desc">默认条数</span>
	                <el-input-number v-model="searchConfig.defaultLimit" :min="1" :max="20" size="small" />
	              </label>
	              <label>
	                <span class="setting-desc">最大条数</span>
	                <el-input-number v-model="searchConfig.maxLimit" :min="1" :max="20" size="small" />
	              </label>
	              <label>
	                <span class="setting-desc">超时（秒）</span>
	                <el-input-number v-model="searchConfig.requestTimeoutSeconds" :min="3" :max="60" size="small" />
	              </label>
	            </div>
	          </div>

	          <div class="actions">
	            <el-button type="primary" :loading="savingSearchConfig" @click="saveSearchConfig">保存搜索配置</el-button>
	          </div>
	        </div>
	      </el-tab-pane>

	      <el-tab-pane label="记忆管理" name="memory">
	        <div v-loading="memoryConfigLoading" class="memory-settings">
          <div class="memory-row">
            <div>
              <div class="setting-title">启用记忆</div>
              <div class="setting-desc">启用后会保留讨论上下文，提高多轮分析连贯性</div>
            </div>
            <el-switch v-model="memoryConfig.enabled" />
          </div>

          <div class="memory-block">
            <div class="setting-title">保留最近讨论轮次（{{ memoryConfig.recentRoundsKeep }}轮）</div>
            <el-slider v-model="memoryConfig.recentRoundsKeep" :min="1" :max="10" />
          </div>
          <div class="memory-block">
            <div class="setting-title">最大关键事实数（{{ memoryConfig.maxKeyFacts }}条）</div>
            <el-slider v-model="memoryConfig.maxKeyFacts" :min="5" :max="100" />
            <div class="setting-desc" style="margin-top:4px">保存到记忆库的事实上限。单次分析注入 Prompt 最多 20 条，超出部分只用于历史检索。</div>
          </div>
          <div class="memory-block">
            <div class="setting-title">摘要最大长度（{{ memoryConfig.summaryMaxLength }}字）</div>
            <el-slider v-model="memoryConfig.summaryMaxLength" :min="100" :max="2000" />
            <div class="setting-desc" style="margin-top:4px">保存到记忆库的摘要上限。单次分析注入 Prompt 最多 1000 字，超出部分只用于历史检索。</div>
          </div>
          <div class="actions">
            <el-button type="primary" :loading="savingMemoryConfig" @click="saveMemoryConfig">保存记忆设置</el-button>
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="通知设置" name="notification">
        <div v-loading="notificationConfigLoading" class="mcp-settings">
          <el-alert
            type="info"
            show-icon
            :closable="false"
            title="分析任务完成后，通过飞书/企业微信推送通知。测试会使用当前填写的 Webhook，不会保存或启用真实通知。"
          />
          <div class="memory-row">
            <div>
              <div class="setting-title">启用通知</div>
              <div class="setting-desc">总开关，关闭后所有渠道均不发送通知</div>
            </div>
            <el-switch v-model="notificationConfig.enabled" />
          </div>

          <div class="memory-block">
            <div class="setting-title">详情页 URL 模板</div>
            <el-input
              v-model="notificationConfig.detailUrlTemplate"
              placeholder="https://your-domain.com/?stockCode={stockCode}"
            />
            <div class="setting-desc" style="margin-top:4px">用 {stockCode} 占位，通知按钮将链接到此页面</div>
          </div>

          <div class="memory-block">
            <div class="setting-title" style="margin-bottom:8px">飞书</div>
            <div class="memory-row" style="border:none;padding-top:0">
              <div>
                <span>启用飞书通知</span>
              </div>
              <el-switch v-model="notificationConfig.feishu.enabled" />
            </div>
            <el-input
              v-model="notificationConfig.feishu.webhookUrl"
              :placeholder="notificationConfig.feishu.webhookConfigured ? '已配置，留空则保持不变' : 'Webhook 地址'"
              style="margin-bottom:8px"
            />
            <el-input
              v-model="notificationConfig.feishu.secret"
              type="password"
              show-password
              :placeholder="notificationConfig.feishu.secretConfigured ? '已配置，留空则保持不变' : '签名密钥（可选）'"
            />
            <div style="margin-top:8px">
              <el-button
                size="small"
                :loading="testingChannel === 'feishu'"
                @click="testNotificationChannel('feishu')"
              >测试飞书</el-button>
            </div>
          </div>

          <div class="memory-block">
            <div class="setting-title" style="margin-bottom:8px">企业微信</div>
            <div class="memory-row" style="border:none;padding-top:0">
              <div>
                <span>启用企微通知</span>
              </div>
              <el-switch v-model="notificationConfig.wecom.enabled" />
            </div>
            <el-input
              v-model="notificationConfig.wecom.webhookUrl"
              :placeholder="notificationConfig.wecom.webhookConfigured ? '已配置，留空则保持不变' : 'Webhook 地址'"
              style="margin-bottom:8px"
            />
            <div style="margin-top:8px">
              <el-button
                size="small"
                :loading="testingChannel === 'wecom'"
                @click="testNotificationChannel('wecom')"
              >测试企微</el-button>
            </div>
          </div>

          <div class="memory-block">
            <div class="setting-title">重试配置</div>
            <div style="display:flex;gap:16px;flex-wrap:wrap">
              <div>
                <span class="setting-desc">最大重试次数</span>
                <el-input-number v-model="notificationConfig.retry.maxAttempts" :min="1" :max="10" size="small" />
              </div>
              <div>
                <span class="setting-desc">重试间隔(ms)</span>
                <el-input-number v-model="notificationConfig.retry.backoffDelay" :min="500" :max="30000" :step="500" size="small" />
              </div>
              <div>
                <span class="setting-desc">间隔乘数</span>
                <el-input-number v-model="notificationConfig.retry.backoffMultiplier" :min="1" :max="5" :step="0.5" :precision="1" size="small" />
              </div>
            </div>
          </div>

          <div class="actions">
            <el-button type="primary" :loading="savingNotificationConfig" @click="saveNotificationConfig">保存通知设置</el-button>
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="MCP服务" name="mcp">
        <div class="mcp-settings" v-loading="mcpLoading">
          <div class="mcp-header">
            <span class="setting-desc">配置外部 MCP 服务，作为 Agent 工具扩展层</span>
            <el-button size="small" type="primary" @click="showMcpCreateDialog">+ 新建服务</el-button>
          </div>

          <div v-if="mcpServers.length === 0" class="empty-hint" style="margin-bottom:12px">
            暂无 MCP 服务，点击右上角"新建服务"开始接入
          </div>

          <div v-for="row in mcpServers" :key="row.id" class="mcp-server-card">
            <div class="mcp-server-left">
              <div class="mcp-server-info">
                <div class="mcp-server-name">
                  {{ row.name }}
                  <el-tag size="small" :type="transportTagType(row.transport)" class="mcp-transport-tag">{{ row.transport }}</el-tag>
                </div>
                <div class="mcp-server-endpoint">{{ row.endpoint || row.command || '-' }}</div>
              </div>
            </div>
            <div class="mcp-server-right">
              <el-switch
                :model-value="row.enabled"
                size="small"
                @change="(val) => toggleMcpEnabled(row, val)"
              />
              <el-tag v-if="row.lastTestAt" :type="row.lastTestStatus === 'OK' ? 'success' : 'danger'" size="small">
                {{ row.lastTestStatus === 'OK' ? '正常' : '失败' }}
              </el-tag>
              <el-tag v-else size="small" type="info">未测试</el-tag>
              <el-button size="small" :loading="mcpTestingId === row.id" @click="testMcpConnection(row)">测试</el-button>
              <el-button size="small" @click="viewMcpTools(row)">工具</el-button>
              <el-button size="small" @click="editMcpServer(row)">编辑</el-button>
              <el-button size="small" type="danger" @click="deleteMcpServer(row)">删除</el-button>
            </div>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- MCP 新增/编辑弹窗 -->
    <el-dialog v-model="mcpDialogVisible" :title="mcpIsEdit ? '编辑 MCP 服务' : '新建 MCP 服务'" width="min(640px, calc(100vw - 24px))" append-to-body destroy-on-close>
      <el-form :model="mcpForm" label-width="120px">
        <el-form-item label="名称">
          <el-input v-model="mcpForm.name" placeholder="如 Tavily MCP" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="mcpForm.description" type="textarea" :rows="2" />
        </el-form-item>
        <el-form-item label="传输方式">
          <el-select v-model="mcpForm.transport" style="width: 100%">
            <el-option label="Streamable HTTP（推荐）" value="STREAMABLE_HTTP" />
            <el-option label="SSE" value="SSE" />
            <el-option label="STDIO（仅管理员/本地）" value="STDIO" />
          </el-select>
          <div class="form-hint" v-if="mcpForm.transport === 'STDIO'">
            STDIO 需后端启用 agentinvest.mcp.allow-stdio=true 才能保存
          </div>
        </el-form-item>
        <el-form-item label="端点 URL" v-if="mcpForm.transport !== 'STDIO'">
          <el-input v-model="mcpForm.endpoint" placeholder="https://example.com/mcp" />
        </el-form-item>
        <template v-else>
          <el-form-item label="命令">
            <el-input v-model="mcpForm.command" placeholder="如 npx" />
          </el-form-item>
          <el-form-item label="参数">
            <el-input v-model="mcpArgsText" type="textarea" :rows="2" placeholder="一行一个参数" />
          </el-form-item>
          <el-form-item label="环境变量">
            <el-input v-model="mcpEnvText" type="textarea" :rows="3" placeholder="KEY=value 一行一个" />
          </el-form-item>
        </template>
        <el-form-item label="HTTP 头" v-if="mcpForm.transport !== 'STDIO'">
          <el-input v-model="mcpHeadersText" type="textarea" :rows="2" placeholder="Authorization=Bearer xxx 一行一个" />
        </el-form-item>
        <el-form-item label="超时（毫秒）">
          <el-input-number v-model="mcpForm.requestTimeoutMs" :min="1000" :max="300000" :step="1000" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="mcpForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="mcpDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="mcpSaving" @click="saveMcpServer">保存</el-button>
      </template>
    </el-dialog>

    <!-- MCP 工具列表弹窗 -->
    <el-dialog v-model="mcpToolsDialogVisible" :title="`${mcpToolsServerName} - 工具列表`" width="min(720px, 92vw)" append-to-body destroy-on-close>
      <div v-loading="mcpToolsLoading">
        <el-alert
          title="远端只读声明仅供参考；只有在这里显式允许的工具，Agent 才能调用。"
          type="warning"
          :closable="false"
          show-icon
          style="margin-bottom: 12px"
        />
        <el-empty v-if="!mcpToolsLoading && mcpToolsList.length === 0" description="该 MCP 服务暂无工具" />
        <el-collapse v-else>
          <el-collapse-item v-for="t in mcpToolsList" :key="t.exposedName" :name="t.exposedName">
            <template #title>
              <div class="tool-title">
                <span class="tool-name">{{ t.name }}</span>
                <el-tag v-if="t.remoteReadOnlyHint" size="small" type="info">远端声称只读</el-tag>
                <el-tag size="small" type="info" class="tool-tag">{{ t.exposedName }}</el-tag>
              </div>
            </template>
            <div class="tool-permission">
              <el-checkbox
                :model-value="t.allowed"
                :disabled="Boolean(mcpToolPermissionSaving)"
                @change="(allowed) => updateMcpToolPermission(t, allowed)"
              >允许 Agent 调用</el-checkbox>
              <span class="form-hint">授权依据保存在本地，远端 annotations 不参与权限判定。</span>
            </div>
            <div class="tool-desc">{{ t.description || '无描述' }}</div>
            <pre v-if="t.inputSchema" class="tool-schema">{{ JSON.stringify(t.inputSchema, null, 2) }}</pre>
          </el-collapse-item>
        </el-collapse>
      </div>
    </el-dialog>

    <!-- 新增 / 编辑 Provider 弹窗 -->
    <el-dialog
      v-model="providerDialogVisible"
      :title="editingProvider.isNew ? '添加 OpenAI 兼容模型' : '编辑模型配置'"
      width="min(620px, calc(100vw - 24px))"
      append-to-body
      destroy-on-close
    >
      <el-alert
        class="provider-protocol-alert"
        title="当前接入类型：OpenAI 兼容接口"
        description="系统使用 Bearer API Key，并向 Base URL 下的 /chat/completions 发起请求。Anthropic、Azure OpenAI 等原生协议暂不支持。"
        type="info"
        :closable="false"
        show-icon
      />
      <el-form :model="editingProvider" label-width="110px" class="provider-form">
        <!-- 预设供应商选择（新增时展示） -->
        <el-form-item v-if="editingProvider.isNew" label="配置模板" required>
          <el-select
            v-model="selectedPreset"
            placeholder="选择预设，或接入其他兼容接口"
            style="width: 100%"
            @change="applyPreset"
          >
            <el-option
              v-for="p in PROVIDER_PRESETS"
              :key="p.providerId"
              :label="p.label"
              :value="p.providerId"
            >
              <span style="display: inline-flex; align-items: center; gap: 6px">
                <Icon v-if="getProviderIcon(p.providerId)" :icon="getProviderIcon(p.providerId)" :width="16" :height="16" />
                <span v-else><Icon icon="mdi:help-circle-outline" :width="16" :height="16" /></span>
                {{ p.label }}
              </span>
              <span style="color: #999; float: right; font-size: 12px">{{ p.modelName }}</span>
            </el-option>
            <el-option label="⚙ 其他 OpenAI 兼容接口" value="custom">
              <span style="display: inline-flex; align-items: center; gap: 6px">
                <Icon icon="mdi:cog-outline" :width="14" :height="14" /> 其他 OpenAI 兼容接口
              </span>
            </el-option>
          </el-select>
        </el-form-item>

        <el-form-item label="配置名称" required>
          <el-input
            v-model="editingProvider.providerName"
            clearable
            placeholder="用于列表展示，如：公司内部模型"
            @input="clearProviderTestResult"
          />
        </el-form-item>

        <el-form-item label="Base URL" required>
          <el-input
            v-model="editingProvider.baseUrl"
            clearable
            placeholder="如 https://api.openai.com/v1"
            @input="clearProviderTestResult"
          />
          <div class="provider-field-hint">
            实际请求：<code>{{ providerRequestPreview || '填写后显示请求地址' }}</code>
          </div>
        </el-form-item>

        <el-form-item label="API Key" required>
          <el-input
            v-model="editingProvider.apiKey"
            type="password"
            show-password
            :placeholder="editingProvider.apiKeyConfigured ? '已配置，留空不修改' : '请粘贴您的 API Key'"
            @input="clearProviderTestResult"
          />
          <div class="provider-field-hint">API Key 将由服务端加密保存，页面不会回显明文。</div>
        </el-form-item>

        <!-- 模型名自由填写；下方为少量示例快捷填入 -->
        <el-form-item label="模型 ID" required>
          <el-input
            v-model="editingProvider.modelName"
            clearable
            placeholder="填写供应商开放平台中的模型编码"
            @input="clearProviderTestResult"
          />
          <div
            v-if="getSuggestedModels(editingProvider.providerId).length"
            class="model-suggestions"
          >
            <span class="model-suggestions-label">示例（点击填入）</span>
            <div class="model-suggestion-chips">
              <el-button
                v-for="m in getSuggestedModels(editingProvider.providerId)"
                :key="m"
                link
                type="primary"
                size="small"
                @click="applySuggestedModel(m)"
              >
                {{ m }}
              </el-button>
            </div>
          </div>
        </el-form-item>

        <!-- 高级设置（可折叠） -->
        <el-collapse v-model="advancedOpen" class="provider-advanced">
          <el-collapse-item title="高级设置" name="adv">
            <el-form-item label="Provider ID">
              <el-input
                v-model="editingProvider.providerId"
                disabled
              />
              <span class="provider-field-hint">系统标识，创建后不可修改。</span>
            </el-form-item>
            <el-form-item label="温度">
              <el-input-number
                v-model="editingProvider.temperature"
                :min="0"
                :max="2"
                :step="0.1"
                :precision="1"
                controls-position="right"
              />
              <span class="temp-hint">较低 = 输出更稳定，较高 = 更具创造性</span>
            </el-form-item>
            <el-form-item label="最大输出 Token">
              <el-input-number
                v-model="editingProvider.maxTokens"
                :min="256"
                :max="131072"
                :step="256"
                controls-position="right"
              />
              <span class="temp-hint">作为模型单次生成的输出上限，默认 4096</span>
            </el-form-item>
          </el-collapse-item>
        </el-collapse>

        <el-form-item label="启用">
          <el-switch v-model="editingProvider.active" />
          <span class="provider-field-hint provider-enable-hint">启用时，保存前会先验证连接。</span>
        </el-form-item>

        <el-alert
          v-if="providerTestResult"
          class="provider-test-result"
          :title="providerTestResult.message"
          :type="providerTestResult.success ? 'success' : 'error'"
          :closable="false"
          show-icon
        />
      </el-form>
      <template #footer>
        <div class="provider-dialog-footer">
          <el-button
            :loading="testingEditingProvider"
            :disabled="savingProvider"
            @click="testEditingProviderConnection"
          >测试连接</el-button>
          <div class="provider-dialog-footer-actions">
            <el-button @click="providerDialogVisible = false">取消</el-button>
            <el-button
              type="primary"
              :loading="savingProvider"
              :disabled="testingEditingProvider"
              @click="saveEditingProvider"
            >保存</el-button>
          </div>
        </div>
      </template>
    </el-dialog>
  </el-dialog>
</template>

<script setup>
import { hasUnknownUsage, totalUsageCost } from '../utils/llmUsage.js'
import '@/utils/iconSetup'
import { computed, ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Icon } from '@iconify/vue'
import { modelConfigApi } from '@/api/modelConfig'
import { memoryConfigApi } from '@/api/memoryConfig'
import { notificationConfigApi } from '@/api/notificationConfig'
import { searchConfigApi } from '@/api/searchConfig'
import { mcpApi } from '@/api/mcp'
import { useTheme } from '@/composables/useTheme'
import {
  OPENAI_COMPATIBLE_PROVIDER_PRESETS,
  canUseStoredProviderConnectionTest,
  createCustomProviderId,
  normalizeProviderBaseUrl,
  providerChatCompletionsUrl,
  validateOpenAiCompatibleProviderDraft
} from '@/utils/modelProviderConfig'
import { getProviderIcon } from '@/utils/providerIcons'
import { normalizeMemoryConfig } from '@/utils/memoryConfig'

defineProps({
  modelValue: {
    type: Boolean,
    default: false
  }
})
const emit = defineEmits(['update:modelValue'])

const settingsTabs = [{ label:'外观', value:'appearance' }, { label:'模型配置', value:'model' }, { label:'搜索配置', value:'search' }, { label:'记忆管理', value:'memory' }, { label:'通知设置', value:'notification' }, { label:'MCP 服务', value:'mcp' }]
const activeTab = ref('appearance')
const { theme: currentTheme, setTheme } = useTheme()

// ==================== 模型配置 ====================

const PROVIDER_PRESETS = OPENAI_COMPATIBLE_PROVIDER_PRESETS

const modelConfigLoading = ref(false)
const modelConfigs = ref([])
const usageQualityDays = ref(7)
const usageQualityDayOptions = [
  { label: '7 天', value: 7 },
  { label: '30 天', value: 30 },
  { label: '90 天', value: 90 }
]
const usageQualityLoading = ref(false)
const usageQualityRows = ref([])
const testingProviderId = ref('')
const togglingProviderId = ref('')
const providerDialogVisible = ref(false)
const savingProvider = ref(false)
const testingEditingProvider = ref(false)
const providerTestResult = ref(null)
const originalProviderConnection = ref(null)
const selectedPreset = ref('')
const advancedOpen = ref([])
const editingProvider = ref({
  isNew: true,
  providerId: '',
  providerName: '',
  modelName: '',
  baseUrl: '',
  apiKey: '',
  apiKeyConfigured: false,
  active: true,
  temperature: 0.7,
  maxTokens: 4096,
  sortOrder: 0
})
const providerRequestPreview = computed(() => providerChatCompletionsUrl(editingProvider.value.baseUrl))
const memoryConfigLoading = ref(false)
const memoryConfig = ref(normalizeMemoryConfig({}))

// ==================== 搜索配置 ====================

const searchConfigLoading = ref(false)
const savingSearchConfig = ref(false)
const testingSearchProvider = ref('')
const searchConfig = ref({
  enabled: true,
  defaultProvider: 'BOCHA',
  bochaApiKey: '',
  deepseekApiKey: '',
  bochaApiKeyConfigured: false,
  deepseekApiKeyConfigured: false,
  bochaBaseUrl: 'https://api.bocha.cn',
  tavilyApiKey: '',
  tavilyApiKeyConfigured: false,
  tavilyBaseUrl: 'https://api.tavily.com',
  tavilySearchDepth: 'basic',
  defaultLimit: 10,
  maxLimit: 20,
  requestTimeoutSeconds: 15
})
// ==================== MCP 服务管理 ====================

const mcpLoading = ref(false)
const mcpServers = ref([])
const mcpDialogVisible = ref(false)
const mcpIsEdit = ref(false)
const mcpSaving = ref(false)
const mcpTestingId = ref(null)
const mcpForm = reactive({
  id: null,
  name: '',
  description: '',
  transport: 'STREAMABLE_HTTP',
  endpoint: '',
  command: '',
  args: [],
  env: {},
  headers: {},
  requestTimeoutMs: 30000,
  enabled: true
})
const mcpArgsText = ref('')
const mcpEnvText = ref('')
const mcpHeadersText = ref('')

const mcpToolsDialogVisible = ref(false)
const mcpToolsLoading = ref(false)
const mcpToolsServerName = ref('')
const mcpToolsList = ref([])
const mcpToolsServer = ref(null)
const mcpToolPermissionSaving = ref('')

// ==================== 通知配置 ====================

const notificationConfigLoading = ref(false)
const testingChannel = ref('')
const notificationConfig = ref({
  enabled: false,
  detailUrlTemplate: '',
  feishu: { enabled: false, webhookUrl: '', webhookConfigured: false, secret: '', secretConfigured: false },
  wecom: { enabled: false, webhookUrl: '', webhookConfigured: false },
  retry: { maxAttempts: 3, backoffDelay: 1000, backoffMultiplier: 2.0 }
})

const buildNotificationConfigPayload = () => {
  const cfg = notificationConfig.value
  return {
    enabled: cfg.enabled,
    detailUrlTemplate: cfg.detailUrlTemplate,
    feishu: {
      enabled: cfg.feishu.enabled,
      webhookUrl: cfg.feishu.webhookUrl,
      secret: cfg.feishu.secret || undefined
    },
    wecom: {
      enabled: cfg.wecom.enabled,
      webhookUrl: cfg.wecom.webhookUrl
    },
    retry: {
      maxAttempts: cfg.retry.maxAttempts,
      backoffDelay: cfg.retry.backoffDelay,
      backoffMultiplier: cfg.retry.backoffMultiplier
    }
  }
}

const notificationChannelLabel = (channelId) => {
  if (channelId === 'feishu') return '飞书'
  if (channelId === 'wecom') return '企微'
  return channelId
}

const loadNotificationConfig = async () => {
  notificationConfigLoading.value = true
  try {
    const res = await notificationConfigApi.getConfig()
    const d = res.data || {}
    notificationConfig.value = {
      enabled: d.enabled ?? false,
      detailUrlTemplate: d.detailUrlTemplate ?? '',
      feishu: {
        enabled: d.feishu?.enabled ?? false,
        webhookUrl: d.feishu?.webhookUrl ?? '',
        webhookConfigured: d.feishu?.webhookConfigured ?? false,
        secret: '',
        secretConfigured: d.feishu?.secretConfigured ?? false
      },
      wecom: {
        enabled: d.wecom?.enabled ?? false,
        webhookUrl: '',
        webhookConfigured: d.wecom?.webhookConfigured ?? false
      },
      retry: {
        maxAttempts: d.retry?.maxAttempts ?? 3,
        backoffDelay: d.retry?.backoffDelay ?? 1000,
        backoffMultiplier: d.retry?.backoffMultiplier ?? 2.0
      }
    }
  } catch (error) {
    ElMessage.error(error.message || '加载通知配置失败')
  } finally {
    notificationConfigLoading.value = false
  }
}

const savingNotificationConfig = ref(false)
const saveNotificationConfig = async () => {
  if (savingNotificationConfig.value) return
  savingNotificationConfig.value = true
  try {
    await notificationConfigApi.saveConfig(buildNotificationConfigPayload())
    ElMessage.success('通知配置已保存')
    await loadNotificationConfig()
  } catch (error) {
    ElMessage.error(error.message || '保存通知配置失败')
  } finally {
    savingNotificationConfig.value = false
  }
}

const testNotificationChannel = async (channelId) => {
  testingChannel.value = channelId
  try {
    const res = await notificationConfigApi.testChannel(channelId, buildNotificationConfigPayload())
    if (res.data?.success) {
      ElMessage.success(`${notificationChannelLabel(channelId)} 测试成功`)
    } else {
      ElMessage.error(res.data?.message || '测试失败')
    }
  } catch (error) {
    ElMessage.error(error.message || '测试失败')
  } finally {
    testingChannel.value = ''
  }
}

const loadSearchConfig = async () => {
  searchConfigLoading.value = true
  try {
    const res = await searchConfigApi.getConfig()
    const d = res.data || {}
    searchConfig.value = {
      enabled: d.enabled ?? true,
      defaultProvider: d.defaultProvider ?? 'BOCHA',
      bochaApiKey: '',
      deepseekApiKey: '',
      bochaApiKeyConfigured: d.bochaApiKeyConfigured ?? false,
      deepseekApiKeyConfigured: d.deepseekApiKeyConfigured ?? false,
      bochaBaseUrl: d.bochaBaseUrl ?? 'https://api.bocha.cn',
      tavilyApiKey: '',
      tavilyApiKeyConfigured: d.tavilyApiKeyConfigured ?? false,
      tavilyBaseUrl: d.tavilyBaseUrl ?? 'https://api.tavily.com',
      tavilySearchDepth: d.tavilySearchDepth ?? 'basic',
      defaultLimit: d.defaultLimit ?? 10,
      maxLimit: d.maxLimit ?? 20,
      requestTimeoutSeconds: d.requestTimeoutSeconds ?? 15
    }
  } catch (error) {
    ElMessage.error(error.message || '加载搜索配置失败')
  } finally {
    searchConfigLoading.value = false
  }
}

const saveSearchConfig = async () => {
  savingSearchConfig.value = true
  try {
    const cfg = searchConfig.value
    const res = await searchConfigApi.saveConfig({
      enabled: cfg.enabled,
      defaultProvider: cfg.defaultProvider,
      bochaApiKey: cfg.bochaApiKey || undefined,
      deepseekApiKey: cfg.deepseekApiKey || undefined,
      bochaBaseUrl: cfg.bochaBaseUrl,
      tavilyApiKey: cfg.tavilyApiKey || undefined,
      tavilyBaseUrl: cfg.tavilyBaseUrl,
      tavilySearchDepth: cfg.tavilySearchDepth,
      defaultLimit: cfg.defaultLimit,
      maxLimit: cfg.maxLimit,
      requestTimeoutSeconds: cfg.requestTimeoutSeconds
    })
    ElMessage.success('搜索配置已保存')
    const d = res.data || {}
    searchConfig.value = {
      ...cfg,
      bochaApiKey: '',
      deepseekApiKey: '',
      bochaApiKeyConfigured: !!(d.bochaApiKeyConfigured || cfg.bochaApiKey),
      deepseekApiKeyConfigured: !!(d.deepseekApiKeyConfigured || cfg.deepseekApiKey),
      tavilyApiKey: '',
      tavilyApiKeyConfigured: !!(d.tavilyApiKeyConfigured || cfg.tavilyApiKey)
    }
    return true
  } catch (error) {
    ElMessage.error(error.message || '保存搜索配置失败')
    return false
  } finally {
    savingSearchConfig.value = false
  }
}

const testSearchProvider = async (providerId) => {
  testingSearchProvider.value = providerId
  try {
    const saved = await saveSearchConfig()
    if (!saved) return
    const res = await searchConfigApi.testProvider(providerId)
    if (res.data?.success) {
      ElMessage.success(`${providerId} 测试成功，返回 ${res.data.resultCount ?? 0} 条`)
    } else {
      ElMessage.error(res.data?.message || '测试失败')
    }
  } catch (error) {
    ElMessage.error(error.message || '测试失败')
  } finally {
    testingSearchProvider.value = ''
  }
}

const transportTagType = (t) => {
  if (t === 'STREAMABLE_HTTP') return 'success'
  if (t === 'SSE') return ''
  return 'warning'
}

const parseMcpLines = (text, sep = '=') => {
  if (!text) return {}
  const out = {}
  text.split(/\n+/).forEach(line => {
    const trimmed = line.trim()
    if (!trimmed) return
    const idx = trimmed.indexOf(sep)
    if (idx <= 0) return
    out[trimmed.substring(0, idx).trim()] = trimmed.substring(idx + 1).trim()
  })
  return out
}

const parseMcpArgs = (text) => text ? text.split(/\n+/).map(l => l.trim()).filter(Boolean) : []

const resetMcpForm = () => {
  Object.assign(mcpForm, {
    id: null, name: '', description: '', transport: 'STREAMABLE_HTTP',
    endpoint: '', command: '', args: [], env: {}, headers: {},
    requestTimeoutMs: 30000, enabled: true
  })
  mcpArgsText.value = ''
  mcpEnvText.value = ''
  mcpHeadersText.value = ''
}

const loadMcpServers = async () => {
  mcpLoading.value = true
  try {
    const res = await mcpApi.list()
    mcpServers.value = res.data || []
  } catch (err) {
    ElMessage.error('加载 MCP 服务失败：' + (err.message || ''))
  } finally {
    mcpLoading.value = false
  }
}

const showMcpCreateDialog = () => {
  mcpIsEdit.value = false
  resetMcpForm()
  mcpDialogVisible.value = true
}

const editMcpServer = (row) => {
  mcpIsEdit.value = true
  resetMcpForm()
  const { allowedTools: _permissionOnly, ...editableConfig } = row
  Object.assign(mcpForm, editableConfig)
  mcpArgsText.value = (row.args || []).join('\n')
  mcpEnvText.value = Object.entries(row.env || {}).map(([k, v]) => `${k}=${v}`).join('\n')
  mcpHeadersText.value = Object.entries(row.headers || {}).map(([k, v]) => `${k}=${v}`).join('\n')
  mcpDialogVisible.value = true
}

const saveMcpServer = async () => {
  if (!mcpForm.name.trim()) {
    ElMessage.warning('请填写名称')
    return
  }
  mcpSaving.value = true
  try {
    const { allowedTools: _permissionOnly, ...editableForm } = mcpForm
    const payload = {
      ...editableForm,
      args: parseMcpArgs(mcpArgsText.value),
      env: parseMcpLines(mcpEnvText.value, '='),
      headers: parseMcpLines(mcpHeadersText.value, '=')
    }
    if (mcpIsEdit.value && mcpForm.id) {
      await mcpApi.update(mcpForm.id, payload)
    } else {
      await mcpApi.create(payload)
    }
    ElMessage.success('保存成功')
    mcpDialogVisible.value = false
    await loadMcpServers()
  } catch (err) {
    ElMessage.error('保存失败：' + (err.response?.data?.message || err.message || ''))
  } finally {
    mcpSaving.value = false
  }
}

const toggleMcpEnabled = async (row, val) => {
  try {
    await mcpApi.update(row.id, { ...row, enabled: val })
    row.enabled = val
    ElMessage.success(val ? '已启用' : '已停用')
  } catch (err) {
    ElMessage.error('更新失败：' + (err.message || ''))
  }
}

const testMcpConnection = async (row) => {
  mcpTestingId.value = row.id
  try {
    const res = await mcpApi.test(row.id)
    const data = res.data || {}
    if (data.success) {
      ElMessage.success(data.message || '连接成功')
    } else {
      ElMessage.error('连接失败：' + (data.message || ''))
    }
    await loadMcpServers()
  } catch (err) {
    ElMessage.error('测试失败：' + (err.response?.data?.message || err.message || ''))
  } finally {
    mcpTestingId.value = null
  }
}

const viewMcpTools = async (row) => {
  mcpToolsDialogVisible.value = true
  mcpToolsServerName.value = row.name
  mcpToolsServer.value = row
  mcpToolsList.value = []
  mcpToolsLoading.value = true
  try {
    const res = await mcpApi.tools(row.id)
    mcpToolsList.value = res.data || []
  } catch (err) {
    ElMessage.error('获取工具列表失败：' + (err.response?.data?.message || err.message || ''))
  } finally {
    mcpToolsLoading.value = false
  }
}

const updateMcpToolPermission = async (tool, allowed) => {
  const server = mcpToolsServer.value
  if (!server) return
  mcpToolPermissionSaving.value = tool.name
  try {
    const res = await mcpApi.setToolPermission(server.id, tool.name, allowed)
    Object.assign(server, res.data || {})
    tool.allowed = allowed
    ElMessage.success(allowed ? '已允许该工具' : '已撤销工具权限')
  } catch (err) {
    ElMessage.error('更新工具权限失败：' + (err.response?.data?.message || err.message || ''))
  } finally {
    mcpToolPermissionSaving.value = ''
  }
}

const deleteMcpServer = async (row) => {
  try {
    await ElMessageBox.confirm(`确定删除 MCP 服务 "${row.name}"？`, '提示', { type: 'warning' })
    await mcpApi.delete(row.id)
    ElMessage.success('已删除')
    await loadMcpServers()
  } catch (err) {
    if (err !== 'cancel') ElMessage.error('删除失败：' + (err.message || ''))
  }
}

const getSuggestedModels = (providerId) => {
  const id = String(providerId || '').trim()
  const preset = PROVIDER_PRESETS.find(p => p.providerId === id)
  return preset?.suggestedModels?.length ? preset.suggestedModels : []
}

const applyPreset = (presetId) => {
  providerTestResult.value = null
  if (presetId === 'custom') {
    editingProvider.value = {
      ...editingProvider.value,
      providerId: createCustomProviderId(),
      providerName: '',
      modelName: '',
      baseUrl: ''
    }
    return
  }
  const preset = PROVIDER_PRESETS.find(p => p.providerId === presetId)
  if (!preset) return
  editingProvider.value = {
    ...editingProvider.value,
    providerId: preset.providerId,
    providerName: preset.providerName,
    modelName: preset.modelName,
    baseUrl: preset.baseUrl
  }
}

const clearProviderTestResult = () => {
  providerTestResult.value = null
}

const applySuggestedModel = (modelName) => {
  editingProvider.value.modelName = modelName
  clearProviderTestResult()
}

const openAddProviderDialog = () => {
  selectedPreset.value = ''
  advancedOpen.value = []
  providerTestResult.value = null
  originalProviderConnection.value = null
  editingProvider.value = {
    isNew: true,
    providerId: '',
    providerName: '',
    modelName: '',
    baseUrl: '',
    apiKey: '',
    apiKeyConfigured: false,
    active: true,
    temperature: 0.7,
    maxTokens: 4096,
    sortOrder: modelConfigs.value.length + 1
  }
  providerDialogVisible.value = true
}

const openEditProviderDialog = (row) => {
  selectedPreset.value = row.providerId
  advancedOpen.value = []
  providerTestResult.value = null
  originalProviderConnection.value = {
    providerId: row.providerId,
    baseUrl: row.baseUrl,
    modelName: row.modelName
  }
  editingProvider.value = { isNew: false, ...row, apiKey: '' }
  providerDialogVisible.value = true
}

const saveEditingProvider = async () => {
  const validationMessage = validateOpenAiCompatibleProviderDraft(editingProvider.value)
  if (validationMessage) {
    ElMessage.warning(validationMessage)
    return
  }
  const providerId = String(editingProvider.value.providerId).trim()
  const providerName = String(editingProvider.value.providerName).trim()
  const modelName = String(editingProvider.value.modelName).trim()
  const baseUrl = normalizeProviderBaseUrl(editingProvider.value.baseUrl)
  editingProvider.value.providerName = providerName
  editingProvider.value.modelName = modelName
  editingProvider.value.baseUrl = baseUrl
  savingProvider.value = true
  try {
    await modelConfigApi.saveProvider(providerId, {
      providerName,
      modelName,
      baseUrl,
      apiKey: editingProvider.value.apiKey,
      // 与后端 LlmProviderConfigForm.activeFlag 一致（勿用 active，否则无法反序列化）
      activeFlag: editingProvider.value.active,
      temperature: editingProvider.value.temperature ?? 0.7,
      maxTokens: editingProvider.value.maxTokens ?? 4096,
      sortOrder: editingProvider.value.sortOrder ?? 0
    })
    ElMessage.success(`已保存 ${providerId}`)
    providerDialogVisible.value = false
    await loadModelConfigs()
  } catch (error) {
    ElMessage.error(error.message || '保存失败')
  } finally {
    savingProvider.value = false
  }
}

const testEditingProviderConnection = async () => {
  const validationMessage = validateOpenAiCompatibleProviderDraft(editingProvider.value)
  if (validationMessage) {
    ElMessage.warning(validationMessage)
    return
  }

  testingEditingProvider.value = true
  providerTestResult.value = null
  try {
    const usesStoredConfiguration = canUseStoredProviderConnectionTest(
      editingProvider.value,
      originalProviderConnection.value
    )
    const res = usesStoredConfiguration
      ? await modelConfigApi.testProviderById(editingProvider.value.providerId)
      : await modelConfigApi.testConnection({
          providerId: editingProvider.value.apiKeyConfigured ? editingProvider.value.providerId : undefined,
          baseUrl: normalizeProviderBaseUrl(editingProvider.value.baseUrl),
          modelName: String(editingProvider.value.modelName).trim(),
          apiKey: editingProvider.value.apiKey || undefined
        })
    const success = Boolean(res.data?.successFlag)
    providerTestResult.value = {
      success,
      message: success
        ? (usesStoredConfiguration ? '已保存配置连接成功' : '连接成功，可以保存此配置')
        : (res.data?.message || '连接测试失败')
    }
  } catch (error) {
    providerTestResult.value = {
      success: false,
      message: error.message || '连接测试失败'
    }
  } finally {
    testingEditingProvider.value = false
  }
}

const loadModelConfigs = async () => {
  modelConfigLoading.value = true
  try {
    const res = await modelConfigApi.listProviders()
    modelConfigs.value = (res.data || []).map(item => ({
      ...item,
      // 列表接口返回 activeFlag（LlmProviderConfigVO），供卡片展示
      active: item.activeFlag === true,
      temperature: item.temperature ?? 0.7,
      apiKey: '',
      isNew: false
    }))
  } catch (error) {
    ElMessage.error(error.message || '加载模型配置失败')
  } finally {
    modelConfigLoading.value = false
  }
}

const loadUsageQuality = async () => {
  usageQualityLoading.value = true
  try {
    const res = await modelConfigApi.getUsageQuality(usageQualityDays.value)
    usageQualityRows.value = res.data || []
  } catch (error) {
    ElMessage.error(error.message || '加载调用质量失败')
  } finally {
    usageQualityLoading.value = false
  }
}

const formatUsageRate = (value) => {
  if (value == null) return '-'
  return (Number(value) * 100).toFixed(1) + '%'
}

const formatDuration = (value) => {
  if (value == null) return '-'
  return Number(value).toFixed(0) + 'ms'
}

const totalTokens = (row) => Number(row?.inputTokens || 0) + Number(row?.outputTokens || 0)

const numberValue = (value) => {
  const num = Number(value || 0)
  return Number.isFinite(num) ? num : 0
}

const rowFailureRate = (row) => {
  const calls = numberValue(row?.callCount)
  if (calls <= 0) return 0
  return numberValue(row?.failureCount) / calls
}

const usageDashboardSummary = computed(() => {
  const rows = usageQualityRows.value || []
  const callCount = rows.reduce((sum, row) => sum + numberValue(row.callCount), 0)
  const successCount = rows.reduce((sum, row) => sum + numberValue(row.successCount), 0)
  const fallbackCount = rows.reduce((sum, row) => sum + numberValue(row.fallbackCount), 0)
  const providerUsageCallCount = rows.reduce((sum, row) => sum + numberValue(row.providerUsageCallCount), 0)
  const weightedDuration = rows.reduce((sum, row) => {
    return sum + numberValue(row.avgDurationMs) * numberValue(row.callCount)
  }, 0)
  return {
    callCount,
    successRate: callCount > 0 ? successCount / callCount : null,
    avgDurationMs: callCount > 0 ? weightedDuration / callCount : null,
    costEstimate: totalUsageCost(rows),
    providerUsageRate: callCount > 0 ? providerUsageCallCount / callCount : null,
    fallbackCount
  }
})

const usageQualityRiskRows = computed(() => {
  return [...(usageQualityRows.value || [])]
    .filter(row => rowFailureRate(row) > 0 || numberValue(row.fallbackCount) > 0)
    .sort((a, b) => {
      const scoreA = rowFailureRate(a) * 100 + numberValue(a.fallbackCount)
      const scoreB = rowFailureRate(b) * 100 + numberValue(b.fallbackCount)
      return scoreB - scoreA
    })
    .slice(0, 3)
})

const formatTokens = (value) => {
  const num = Number(value || 0)
  return num >= 10000 ? (num / 10000).toFixed(1) + '万' : String(num)
}

const formatCost = (value) => {
  if (value == null) return '未知'
  return '¥' + Number(value).toFixed(4)
}

const formatUsageMethod = (row) => {
  if (hasUnknownUsage(row)) return '不完整'
  const method = row?.usageMethod
  if (method === 'PROVIDER_USAGE') return '供应商'
  if (method === 'MIXED') return '混合'
  if (method === 'CHAR_COUNT_ESTIMATE') return '估算'
  return row?.usageEstimated === false ? '供应商' : '估算'
}

const usageMethodTagType = (row) => {
  if (hasUnknownUsage(row)) return 'warning'
  const method = row?.usageMethod
  if (method === 'PROVIDER_USAGE') return 'success'
  if (method === 'MIXED') return 'warning'
  return 'info'
}

const usageSuccessTagType = (row) => {
  const rate = Number(row?.successRate)
  if (Number.isNaN(rate)) return 'info'
  if (rate >= 0.95) return 'success'
  if (rate >= 0.8) return 'warning'
  return 'danger'
}

const usageRiskTagType = (row) => {
  return rowFailureRate(row) >= 0.2 ? 'danger' : 'warning'
}

/** 列表页直接切换启用/停用，无需打开编辑弹窗 */
const toggleProviderActive = async (row) => {
  const providerId = String(row.providerId || '').trim()
  if (!providerId || togglingProviderId.value === providerId) return
  togglingProviderId.value = providerId
  const nextActive = !row.active
  try {
    await modelConfigApi.saveProvider(providerId, {
      providerName: row.providerName,
      modelName: row.modelName,
      baseUrl: row.baseUrl,
      activeFlag: nextActive,
      temperature: row.temperature ?? 0.7,
      maxTokens: row.maxTokens ?? 4096,
      sortOrder: row.sortOrder ?? 0
    })
    ElMessage.success(nextActive ? '已启用' : '已停用')
    await loadModelConfigs()
  } catch (error) {
    ElMessage.error(error.message || '切换状态失败')
  } finally {
    if (togglingProviderId.value === providerId) {
      togglingProviderId.value = ''
    }
  }
}

const testProviderConnection = async (row) => {
  testingProviderId.value = row.providerId
  try {
    // API Key 已存储且前端未持有明文（安全设计）：请服务端自行读库测试
    if (!row.apiKey && row.apiKeyConfigured) {
      const res = await modelConfigApi.testProviderById(row.providerId)
      if (res.data?.successFlag) {
        ElMessage.success(`${row.providerId} 测试成功`)
      } else {
        ElMessage.error(res.data?.message || '测试失败')
      }
      return
    }
    // 新增时用户刚输入了 apiKey，直接传输测试
    if (!row.apiKey) {
      ElMessage.warning('请先配置 API Key')
      return
    }
    const res = await modelConfigApi.testConnection({
      baseUrl: row.baseUrl,
      modelName: row.modelName,
      apiKey: row.apiKey
    })
    if (res.data?.successFlag) {
      ElMessage.success(`${row.providerId} 测试成功`)
    } else {
      ElMessage.error(res.data?.message || '测试失败')
    }
  } catch (error) {
    ElMessage.error(error.message || '测试失败')
  } finally {
    testingProviderId.value = ''
  }
}

const deleteProviderConfig = async (row) => {
  const providerId = String(row.providerId || '').trim()
  if (!providerId) {
    modelConfigs.value = modelConfigs.value.filter(item => item !== row)
    return
  }
  try {
    await modelConfigApi.deleteProvider(providerId)
    ElMessage.success(`已删除 ${providerId}`)
    await loadModelConfigs()
  } catch (error) {
    ElMessage.error(error.message || '删除失败')
  }
}

const loadMemoryConfig = async () => {
  memoryConfigLoading.value = true
  try {
    const res = await memoryConfigApi.getConfig()
    memoryConfig.value = normalizeMemoryConfig(res.data)
  } catch (error) {
    ElMessage.error(error.message || '加载记忆配置失败')
  } finally {
    memoryConfigLoading.value = false
  }
}

const savingMemoryConfig = ref(false)
const saveMemoryConfig = async () => {
  if (savingMemoryConfig.value) return
  savingMemoryConfig.value = true
  try {
    await memoryConfigApi.saveConfig(memoryConfig.value)
    ElMessage.success('记忆配置已保存')
  } catch (error) {
    ElMessage.error(error.message || '保存记忆配置失败')
  } finally {
    savingMemoryConfig.value = false
  }
}


const loadAllConfigs = async () => {
  await Promise.all([
    loadModelConfigs(),
    loadUsageQuality(),
    loadSearchConfig(),
    loadMemoryConfig(),
    loadNotificationConfig()
  ])
  loadMcpServers()
}
</script>

<style scoped>
.tab-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  color: var(--text-primary);
  font-weight: 600;
}

.settings-section {
  padding: 4px 2px;
}

.setting-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 16px 0;
  border-bottom: 1px solid var(--border-secondary);
  transition: var(--transition-theme);
}

.setting-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  margin-bottom: 4px;
}

.setting-desc {
  font-size: 13px;
  color: var(--text-secondary);
}

.theme-switcher {
  display: flex;
  gap: 10px;
}

.theme-option {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 14px 20px;
  border: 2px solid var(--border-primary);
  border-radius: var(--radius-md);
  background: var(--bg-tertiary);
  cursor: pointer;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
  transition: all 0.2s ease;
}

.theme-option:hover {
  border-color: var(--border-hover);
  color: var(--text-primary);
}

.theme-option.active {
  border-color: var(--primary-strong);
  background: var(--primary-light);
  color: var(--primary-text);
  font-weight: 600;
}

.theme-option::after {
  content: '✓';
  visibility: hidden;
  margin-left: 2px;
  font-size: 12px;
  color: var(--primary-text);
}

.theme-option.active::after { visibility: visible; }

@media (max-width: 560px) {
  /* 手机上说明在上、三个主题按钮等分在下，文字保持横向完整展示 */
  .setting-row {
    flex-direction: column;
    align-items: stretch;
    gap: 12px;
  }

  .theme-switcher {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
  }

  .theme-option {
    flex-direction: row;
    justify-content: center;
    gap: 6px;
    padding: 10px 6px;
    font-size: var(--fs-aux);
    white-space: nowrap;
  }

  .theme-option svg {
    flex-shrink: 0;
  }
}

.memory-settings,
.mcp-settings {
  padding: 4px 2px;
}

.memory-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 0 14px;
  border-bottom: 1px solid var(--border-secondary);
}

.memory-block {
  margin-top: 16px;
}

.search-provider-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 240px), 1fr));
  gap: 12px;
  margin-top: 16px;
}

.search-provider-card {
  border: 1px solid var(--border-primary);
  border-radius: var(--radius-md, 8px);
  background: var(--bg-secondary);
  padding: 14px;
  min-width: 0;
}

.search-provider-card-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
}

.search-number-row {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
}

.search-number-row label {
  display: flex;
  align-items: center;
  gap: 8px;
}

.memory-desc {
  font-size: 13px;
  color: var(--text-secondary);
}

.actions {
  margin-top: 16px;
}

/* ==================== 模型配置卡片 ==================== */

.empty-hint {
  text-align: center;
  padding: 48px 16px;
  color: var(--text-secondary);
  font-size: 14px;
  border: 1px dashed var(--border-primary);
  border-radius: var(--radius-md, 8px);
}

.provider-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 16px;
  border: 1px solid var(--border-primary);
  border-radius: var(--radius-md, 8px);
  margin-bottom: 8px;
  background: var(--bg-secondary);
  transition: var(--transition-theme, all 0.2s ease);
  flex-wrap: wrap;
  gap: 8px;
}

.provider-card:hover {
  border-color: var(--border-hover);
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.08);
}

.provider-card-left {
  display: flex;
  align-items: center;
  gap: 12px;
  flex: 1;
  min-width: 0;
}

.provider-logo {
  font-size: 22px;
  width: 40px;
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--bg-tertiary);
  border-radius: var(--radius-sm, 6px);
  flex-shrink: 0;
}

.provider-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.provider-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
}

.provider-model {
  font-size: 12px;
  color: var(--primary, #409eff);
  font-family: monospace;
}

.provider-url {
  font-size: 11px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.provider-card-right {
  display: flex;
  align-items: center;
  flex-shrink: 0;
}

.provider-status-tag {
  cursor: pointer;
  user-select: none;
  transition: opacity 0.15s ease;
}

.provider-status-tag:hover:not(.is-toggling) {
  filter: brightness(0.95);
}

.provider-status-tag.is-toggling {
  cursor: wait;
  opacity: 0.65;
  pointer-events: none;
}

.usage-quality-panel {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid var(--border-secondary);
}

.usage-quality-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.usage-quality-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  flex-wrap: wrap;
}

.usage-quality-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 10px;
}

.usage-metric {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 10px;
  border: 1px solid var(--border-secondary);
  border-radius: 8px;
  background: var(--bg-secondary);
  color: var(--text-primary);
}

.usage-metric svg {
  flex-shrink: 0;
  color: var(--accent-primary);
}

.usage-metric-value {
  font-size: 16px;
  font-weight: 700;
  line-height: 1.2;
  overflow-wrap: anywhere;
}

.usage-metric-label {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-secondary);
}

.usage-quality-alerts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 10px;
}

.usage-token-split {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-secondary);
  line-height: 1.2;
}

@media (max-width: 768px) {
  .usage-quality-header {
    flex-direction: column;
  }

  .usage-quality-actions {
    justify-content: flex-start;
    width: 100%;
  }

  .usage-quality-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

/* ==================== 弹窗表单 ==================== */

.provider-form .el-form-item {
  margin-bottom: 18px;
}

.provider-protocol-alert {
  margin-bottom: 20px;
}

.provider-field-hint {
  display: block;
  width: 100%;
  margin-top: 6px;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.provider-field-hint code {
  padding: 2px 5px;
  border-radius: 4px;
  background: var(--bg-secondary);
  color: var(--text-primary);
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
}

.provider-enable-hint {
  display: inline;
  width: auto;
  margin: 0 0 0 10px;
}

.provider-test-result {
  margin-top: 4px;
}

.provider-dialog-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

.provider-dialog-footer-actions {
  display: flex;
  gap: 8px;
}

.provider-advanced {
  margin: -4px 0 12px;
  border: none;
}

.provider-advanced :deep(.el-collapse-item__header) {
  font-size: 13px;
  color: var(--text-secondary);
  border: none;
  padding: 0;
  height: 30px;
  line-height: 30px;
}

.provider-advanced :deep(.el-collapse-item__wrap) {
  border: none;
  background: transparent;
}

.provider-advanced :deep(.el-collapse-item__content) {
  padding-bottom: 0;
}

.provider-advanced .el-form-item {
  margin-bottom: 12px;
}

.temp-hint {
  font-size: 11px;
  color: var(--text-secondary);
  margin-left: 8px;
  white-space: nowrap;
}

.model-suggestions {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.model-suggestions-label {
  font-size: 12px;
  color: var(--text-secondary);
}

.model-suggestion-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  align-items: center;
}

@media (max-width: 560px) {
  .provider-dialog-footer {
    align-items: stretch;
    flex-direction: column;
  }

  .provider-dialog-footer-actions {
    justify-content: flex-end;
  }

  .temp-hint {
    display: block;
    width: 100%;
    margin: 6px 0 0;
    white-space: normal;
  }
}

/* ==================== MCP 服务管理 ==================== */

.mcp-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.mcp-server-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 14px;
  border: 1px solid var(--border-primary);
  border-radius: var(--radius-md, 8px);
  margin-bottom: 8px;
  background: var(--bg-secondary);
  flex-wrap: wrap;
  gap: 8px;
}

.mcp-server-left {
  flex: 1;
  min-width: 0;
}

.mcp-server-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  display: flex;
  align-items: center;
  gap: 6px;
}

.mcp-transport-tag {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11px;
}

.mcp-server-endpoint {
  font-size: 12px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  color: var(--text-secondary);
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mcp-server-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
  flex-wrap: wrap;
}

.form-hint {
  font-size: 12px;
  color: var(--text-tertiary);
  margin-top: 4px;
}

.tool-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  min-width: 0;
}

.tool-name {
  font-weight: 600;
}

.tool-tag {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.tool-desc {
  font-size: 13px;
  color: var(--text-secondary);
  margin-bottom: 8px;
}

.tool-schema {
  background: var(--bg-secondary, #f5f7fa);
  padding: 8px 12px;
  border-radius: 4px;
  font-size: 12px;
  overflow: auto;
  max-height: 240px;
}

.tool-permission {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}
.settings-mobile-nav { display:none; }
@media(max-width:768px) { .settings-mobile-nav { display:block; margin-bottom:16px; width:100%; } .settings-tabs :deep(> .el-tabs__header) { display:none; } }
</style>
