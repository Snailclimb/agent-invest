export const OPENAI_COMPATIBLE_PROVIDER_PRESETS = Object.freeze([
  {
    providerId: 'deepseek',
    label: 'DeepSeek',
    providerName: 'DeepSeek',
    modelName: 'deepseek-v4-flash',
    baseUrl: 'https://api.deepseek.com',
    suggestedModels: ['deepseek-v4-pro', 'deepseek-v4-flash', 'deepseek-chat', 'deepseek-reasoner']
  },
  {
    providerId: 'openai',
    label: 'OpenAI',
    providerName: 'OpenAI',
    modelName: 'gpt-5.4-mini',
    baseUrl: 'https://api.openai.com/v1',
    suggestedModels: ['gpt-5.4', 'gpt-5.4-mini', 'gpt-5.4-nano', 'o3']
  },
  {
    providerId: 'glm',
    label: '智谱 GLM',
    providerName: '智谱 GLM',
    modelName: 'glm-5.1',
    baseUrl: 'https://open.bigmodel.cn/api/paas/v4',
    suggestedModels: ['glm-5.1', 'glm-5', 'glm-5-turbo', 'glm-4.7']
  },
  {
    providerId: 'qwen',
    label: '通义千问',
    providerName: '通义千问',
    modelName: 'qwen-turbo',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    suggestedModels: ['qwen-max', 'qwen-plus', 'qwen-turbo']
  },
  {
    providerId: 'moonshot',
    label: 'Moonshot Kimi',
    providerName: 'Moonshot Kimi',
    modelName: 'moonshot-v1-8k',
    baseUrl: 'https://api.moonshot.cn/v1',
    suggestedModels: ['moonshot-v1-8k', 'moonshot-v1-32k', 'moonshot-v1-128k']
  }
])

export const createCustomProviderId = (now = Date.now()) => {
  const timestamp = Number.isFinite(Number(now)) ? Math.trunc(Number(now)) : Date.now()
  return `custom-${timestamp.toString(36)}`
}

export const normalizeProviderBaseUrl = (baseUrl) => String(baseUrl || '').trim().replace(/\/+$/, '')

export const providerChatCompletionsUrl = (baseUrl) => {
  const normalized = normalizeProviderBaseUrl(baseUrl)
  return normalized ? `${normalized}/chat/completions` : ''
}

export const canUseStoredProviderConnectionTest = (draft, originalConnection) => {
  if (draft?.isNew || !draft?.apiKeyConfigured || String(draft?.apiKey || '').trim()) return false
  if (!originalConnection) return false
  return String(draft?.providerId || '').trim() === String(originalConnection.providerId || '').trim()
    && normalizeProviderBaseUrl(draft?.baseUrl) === normalizeProviderBaseUrl(originalConnection.baseUrl)
    && String(draft?.modelName || '').trim() === String(originalConnection.modelName || '').trim()
}

export const validateOpenAiCompatibleProviderDraft = (draft) => {
  if (!String(draft?.providerId || '').trim()) return '请先选择配置模板'
  if (!String(draft?.providerName || '').trim()) return '请填写配置名称'

  const baseUrl = normalizeProviderBaseUrl(draft?.baseUrl)
  if (!baseUrl) return '请填写 Base URL'
  try {
    const parsed = new URL(baseUrl)
    if (!['http:', 'https:'].includes(parsed.protocol)) return 'Base URL 仅支持 HTTP 或 HTTPS'
  } catch {
    return '请输入有效的 Base URL'
  }

  if (!String(draft?.modelName || '').trim()) return '请填写模型 ID'
  if (!String(draft?.apiKey || '').trim() && !draft?.apiKeyConfigured) return '请填写 API Key'
  return ''
}
