import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

import {
  OPENAI_COMPATIBLE_PROVIDER_PRESETS,
  canUseStoredProviderConnectionTest,
  createCustomProviderId,
  normalizeProviderBaseUrl,
  providerChatCompletionsUrl,
  validateOpenAiCompatibleProviderDraft
} from '../src/utils/modelProviderConfig.js'

const settingsSource = await readFile(
  new URL('../src/components/GlobalSettingsDialog.vue', import.meta.url),
  'utf8'
)

test('OpenAI-compatible presets contain only endpoints supported by the current runtime', () => {
  assert.equal(OPENAI_COMPATIBLE_PROVIDER_PRESETS.some(item => item.providerId === 'claude'), false)
  assert.equal(
    OPENAI_COMPATIBLE_PROVIDER_PRESETS.find(item => item.providerId === 'openai')?.baseUrl,
    'https://api.openai.com/v1'
  )
})

test('custom provider IDs are generated without asking users for an internal identifier', () => {
  assert.equal(createCustomProviderId(123456789), 'custom-21i3v9')
})

test('base URL normalization produces the exact chat completions request preview', () => {
  assert.equal(normalizeProviderBaseUrl(' https://example.com/v1/// '), 'https://example.com/v1')
  assert.equal(providerChatCompletionsUrl('https://example.com/v1/'), 'https://example.com/v1/chat/completions')
})

test('provider validation requires all fields needed by the backend', () => {
  const validDraft = {
    providerId: 'custom-test',
    providerName: '内部模型',
    baseUrl: 'https://example.com/v1',
    modelName: 'example-chat',
    apiKey: 'secret'
  }

  assert.equal(validateOpenAiCompatibleProviderDraft(validDraft), '')
  assert.equal(validateOpenAiCompatibleProviderDraft({ ...validDraft, providerName: '' }), '请填写配置名称')
  assert.equal(validateOpenAiCompatibleProviderDraft({ ...validDraft, baseUrl: 'ftp://example.com' }), 'Base URL 仅支持 HTTP 或 HTTPS')
  assert.equal(validateOpenAiCompatibleProviderDraft({ ...validDraft, apiKey: '' }), '请填写 API Key')
  assert.equal(
    validateOpenAiCompatibleProviderDraft({ ...validDraft, apiKey: '', apiKeyConfigured: true }),
    ''
  )
})

test('an unchanged edit tests the stored provider without asking for the API key again', () => {
  const originalConnection = {
    providerId: 'qwen',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    modelName: 'qwen3.7-flash'
  }
  const editingDraft = {
    ...originalConnection,
    isNew: false,
    apiKey: '',
    apiKeyConfigured: true
  }

  assert.equal(canUseStoredProviderConnectionTest(editingDraft, originalConnection), true)
  assert.equal(
    canUseStoredProviderConnectionTest({ ...editingDraft, modelName: 'qwen-plus' }, originalConnection),
    false
  )
  assert.equal(
    canUseStoredProviderConnectionTest({ ...editingDraft, apiKey: 'replacement-key' }, originalConnection),
    false
  )
})

test('settings dialog exposes protocol scope, request preview, and connection test', () => {
  assert.match(settingsSource, /当前接入类型：OpenAI 兼容接口/)
  assert.match(settingsSource, /providerRequestPreview/)
  assert.match(settingsSource, /testEditingProviderConnection/)
  assert.match(settingsSource, /testProviderById\(editingProvider\.value\.providerId\)/)
  assert.match(settingsSource, /providerId: editingProvider\.value\.apiKeyConfigured/)
  assert.doesNotMatch(settingsSource, /providerId: 'claude'/)
})
