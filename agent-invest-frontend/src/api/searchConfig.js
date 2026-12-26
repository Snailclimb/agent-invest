import api from './index'

export const searchConfigApi = {
  getConfig: () => api.get('/search-config'),
  saveConfig: (data) => api.put('/search-config', data),
  testProvider: (providerId) => api.post(`/search-config/providers/${providerId}/test`)
}
