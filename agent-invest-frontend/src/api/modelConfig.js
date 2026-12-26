import api from './index'

export const modelConfigApi = {
  listProviders: () => api.get('/model-config/providers'),
  saveProvider: (providerId, data) => api.put(`/model-config/providers/${providerId}`, data),
  deleteProvider: (providerId) => api.delete(`/model-config/providers/${providerId}`),
  testConnection: (data) => api.post('/model-config/providers/test-connection', data),
  testProviderById: (providerId) => api.post(`/model-config/providers/${providerId}/test`),
  getUsageQuality: (days = 7) => api.get('/model-config/usage-quality', { params: { days } })
}
