const PROVIDER_ICON_MAP = {
  openai: 'simple-icons:openai',
  claude: 'simple-icons:claude',
  deepseek: 'brand:deepseek',
  glm: 'brand:glm',
  qwen: 'brand:qwen',
  moonshot: 'brand:moonshot'
}

export function getProviderIcon(providerId) {
  return PROVIDER_ICON_MAP[providerId] || null
}
