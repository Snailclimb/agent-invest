import api from './index'

export const skillApi = {
  list: () => api.get('/skill/list'),
  systemList: () => api.get('/skill/system/list'),
  detail: (id) => api.get('/skill/detail', { params: { id } }),
  save: (data) => api.post('/skill/save', data),
  delete: (id) => api.post('/skill/delete', null, { params: { id } }),
  install: (id) => api.post('/skill/system/install', null, { params: { id } }),
  strategySkillList: (strategyId) => api.get('/skill/strategy/list', { params: { strategyId } }),
  bindStrategy: (strategyId, skillIds) => api.post('/skill/strategy/bind', { strategyId, skillIds }),
  getTemplate: () => api.get('/skill/template'),
  validateTemplate: (content) => api.post('/skill/validate-template', content, {
    headers: { 'Content-Type': 'text/plain' }
  }),
  history: (id) => api.get('/skill/history', { params: { id } }),
  historyDetail: (id, version) => api.get('/skill/history/detail', { params: { id, version } }),
  rollback: (id, version) => api.post('/skill/history/rollback', null, { params: { id, version } }),
  usageStats: (id, days = 30) => api.get('/skill/usage-stats', { params: { id, days } })
}
