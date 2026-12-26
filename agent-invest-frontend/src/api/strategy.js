import api from './index'

export const strategyApi = {
  list: () => api.get('/strategy/list'),
  listDebateProviders: () => api.get('/strategy/debate-providers'),
  getDefault: () => api.get('/strategy/default'),
  getById: (id) => api.get(`/strategy/${id}`),
  create: (data) => api.post('/strategy', data),
  update: (id, data) => api.put(`/strategy/${id}`, data),
  delete: (id) => api.delete(`/strategy/${id}`)
}
